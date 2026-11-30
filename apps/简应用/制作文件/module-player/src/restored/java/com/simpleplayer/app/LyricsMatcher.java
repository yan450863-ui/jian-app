package com.simpleplayer.app;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Searches LRCLIB on demand and keeps the user's selected lyrics in app-private storage. */
final class LyricsMatcher {
    static final class Candidate {
        final long id, durationMillis;
        final String title, artist, lyrics;
        Candidate(long id,long durationMillis,String title,String artist,String lyrics) {
            this.id=id; this.durationMillis=durationMillis; this.title=title; this.artist=artist; this.lyrics=lyrics;
        }
        String label() {
            return title+" · "+artist+" · "+PlaybackRules.time(durationMillis)
                    +(lyrics.contains("[")?" · 逐行":" · 全文");
        }
    }
    static List<Candidate> search(String query,long songMillis) throws Exception {
        if(songMillis<=0) throw new IllegalArgumentException("尚未读取到歌曲时长，请加载完成后重试。");
        for(int attempt=0;;attempt++) {
            try { return searchOnce(query,songMillis); }
            catch(ServiceFailure failure) {
                long delay=LyricsServicePolicy.retryDelay(failure.status,failure.retryAfter,attempt);
                if(delay<0) throw failure;
                Thread.sleep(delay);
            } catch(java.net.SocketTimeoutException failure) {
                throw new java.io.IOException("连接 LRCLIB 超时，请检查网络或稍后重试。",failure);
            } catch(java.io.IOException failure) {
                throw new java.io.IOException("无法连接 LRCLIB，请检查网络或稍后重试。",failure);
            }
        }
    }
    private static final class ServiceFailure extends Exception {
        final int status; final String retryAfter;
        ServiceFailure(int status,String retryAfter) {
            super(LyricsServicePolicy.message(status)); this.status=status; this.retryAfter=retryAfter;
        }
    }
    private static List<Candidate> searchOnce(String query,long songMillis) throws Exception {
        String address="https://lrclib.net/api/search?q="+
                URLEncoder.encode(query.trim(),StandardCharsets.UTF_8.name());
        HttpURLConnection connection=(HttpURLConnection)new URL(address).openConnection();
        connection.setConnectTimeout(8000); connection.setReadTimeout(10000);
        connection.setRequestProperty("Accept","application/json");
        connection.setRequestProperty("User-Agent","SimplePlayer/0.8.3 (Android local media player)");
        try {
            int status=connection.getResponseCode();
            if(status!=200) throw new ServiceFailure(status,connection.getHeaderField("Retry-After"));
            ByteArrayOutputStream output=new ByteArrayOutputStream();
            try(InputStream input=connection.getInputStream()) {
                byte[] buffer=new byte[4096]; int n;
                while((n=input.read(buffer))!=-1) {
                    if(output.size()+n>512*1024) throw new IllegalStateException("歌词结果过大");
                    output.write(buffer,0,n);
                }
            }
            JSONArray items=new JSONArray(output.toString(StandardCharsets.UTF_8.name()));
            ArrayList<Candidate> matches=new ArrayList<>();
            for(int i=0;i<items.length();i++) {
                JSONObject item=items.getJSONObject(i);
                double seconds=item.optDouble("duration",Double.NaN);
                if(!LyricsDuration.accepts(songMillis,seconds)) continue;
                String timed=item.isNull("syncedLyrics")?"":item.optString("syncedLyrics","");
                String plain=item.isNull("plainLyrics")?"":item.optString("plainLyrics","");
                String lyrics=timed.isEmpty()?plain:timed;
                if(lyrics.isEmpty() || lyrics.length()>100000) continue;
                matches.add(new Candidate(item.optLong("id"),Math.round(seconds*1000.0),
                        item.optString("trackName","未知歌曲"),item.optString("artistName","未知歌手"),lyrics));
            }
            java.util.Collections.sort(matches,(a,b)->Long.compare(Math.abs(a.durationMillis-songMillis),Math.abs(b.durationMillis-songMillis)));
            return matches.size()>20?new ArrayList<>(matches.subList(0,20)):matches;
        } finally { connection.disconnect(); }
    }
    private static AtomicFile file(Context context,Uri uri) throws Exception {
        byte[] hash=MessageDigest.getInstance("SHA-256").digest(uri.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder name=new StringBuilder("lyrics-");
        for(int i=0;i<16;i++) name.append(String.format(Locale.ROOT,"%02x",hash[i]&255));
        return new AtomicFile(new File(context.getFilesDir(),name+".json"));
    }
    static String load(Context context,Uri uri) {
        try { return new JSONObject(new String(file(context,uri).readFully(),StandardCharsets.UTF_8))
                .optString("lyrics",""); }
        catch(Exception ignored) { return ""; }
    }
    static void save(Context context,Uri uri,Candidate choice) throws Exception {
      synchronized(MusicCatalog.class) {
        JSONObject row=new JSONObject(); row.put("source","LRCLIB"); row.put("id",choice.id);
        row.put("title",choice.title); row.put("artist",choice.artist); row.put("lyrics",choice.lyrics);
        AtomicFile target=file(context,uri); FileOutputStream output=null;
        try {
            output=target.startWrite(); output.write(row.toString().getBytes(StandardCharsets.UTF_8));
            target.finishWrite(output);
        } catch(Exception error) {
            if(output!=null) target.failWrite(output);
            throw error;
        }
      }
    }
}
