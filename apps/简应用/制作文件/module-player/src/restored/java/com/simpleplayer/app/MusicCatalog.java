package com.simpleplayer.app;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import androidx.documentfile.provider.DocumentFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

final class MusicCatalog {
    static final long MIN_DURATION_MS=30_000;
    static final String GLOBAL="global";
    private static final String FILE_NAME="music_library.json";
    static final class Track {
        final long id;
        final String title, artist, address, source, identity;
        final long duration;
        Track(long id,String title,String artist,long duration) {
            this(id,title,artist,duration,ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,id).toString(),GLOBAL);
        }
        Track(long id,String title,String artist,long duration,String address,String source) {
            this(id,title,artist,duration,address,source,"");
        }
        Track(long id,String title,String artist,long duration,String address,String source,String identity) {
            this.id=id; this.title=title; this.artist=artist; this.duration=duration;
            this.address=address; this.source=source;
            this.identity=identity.isEmpty() && source.startsWith("folder:")
                    ? documentPath(Uri.parse(address)) : identity;
        }
        Uri uri() { return Uri.parse(address); }
    }
    private static AtomicFile store(Context context) { return new AtomicFile(new File(context.getFilesDir(),FILE_NAME)); }
    static synchronized List<Track> load(Context context) {
        ArrayList<Track> tracks=new ArrayList<>();
        try {
            JSONArray rows=new JSONArray(new String(store(context).readFully(),StandardCharsets.UTF_8));
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                tracks.add(new Track(row.optLong("id",-1),row.optString("title","未命名音频"),
                        row.optString("artist",""),row.optLong("duration"),
                        row.getString("uri"),row.optString("source",GLOBAL),row.optString("identity","")));
            }
        } catch(Exception ignored) { /* No saved list yet, or a damaged index. */ }
        return tracks;
    }
    static synchronized List<Track> replaceSource(Context context,String source,List<Track> fresh) {
        ArrayList<Track> merged=new ArrayList<>();
        HashSet<String> seen=new HashSet<>();
        for(Track track:load(context)) if(!source.equals(track.source) && seen.add(dedupKey(track))) merged.add(track);
        for(Track track:fresh) if(seen.add(dedupKey(track))) merged.add(track);
        Collections.sort(merged,(left,right)->left.title.toLowerCase(Locale.ROOT)
                .compareTo(right.title.toLowerCase(Locale.ROOT)));
        JSONArray rows=new JSONArray();
        for(Track track:merged) {
            JSONObject row=new JSONObject();
            try {
                row.put("id",track.id); row.put("title",track.title); row.put("artist",track.artist);
                row.put("duration",track.duration); row.put("uri",track.address); row.put("source",track.source);
                row.put("identity",track.identity);
                rows.put(row);
            } catch(Exception ignored) {}
        }
        AtomicFile file=store(context); FileOutputStream output=null;
        try {
            output=file.startWrite(); output.write(rows.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch(Exception error) {
            if(output!=null) file.failWrite(output);
            throw new IllegalStateException("无法保存音乐列表",error);
        }
        return merged;
    }
    private static String dedupKey(Track track) {
        return track.identity.isEmpty() ? track.address : "file:"+track.identity;
    }
    private static String pathKey(String path) {
        if(path==null) return "";
        String value=path.replace('\\','/').toLowerCase(Locale.ROOT);
        while(value.startsWith("/")) value=value.substring(1);
        return value;
    }
    private static String documentPath(Uri uri) {
        try {
            String id=DocumentsContract.getDocumentId(uri);
            int colon=id.indexOf(':');
            return colon<0 ? "" : pathKey(id.substring(colon+1));
        } catch(Exception ignored) { return ""; }
    }
    static List<Track> scan(Context context) { return scanGlobal(context); }
    static List<Track> scanGlobal(Context context) {
        ArrayList<Track> result=new ArrayList<>();
        Uri collection=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String pathColumn=Build.VERSION.SDK_INT>=29?MediaStore.Audio.Media.RELATIVE_PATH:MediaStore.Audio.Media.DATA;
        String[] columns={MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DISPLAY_NAME,MediaStore.Audio.Media.ARTIST,MediaStore.Audio.Media.DURATION,pathColumn};
        String selection=MediaStore.Audio.Media.IS_MUSIC+"!=0 AND "+MediaStore.Audio.Media.DURATION+">=?";
        if(Build.VERSION.SDK_INT>=29) selection+=" AND "+MediaStore.Audio.Media.IS_PENDING+"=0";
        try(Cursor cursor=context.getContentResolver().query(collection,columns,selection,
                new String[]{Long.toString(MIN_DURATION_MS)},
                MediaStore.Audio.Media.TITLE+" COLLATE NOCASE ASC")) {
            if(cursor==null) return result;
            int id=cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
            int title=cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
            int filename=cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
            int artist=cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
            int duration=cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
            int path=cursor.getColumnIndexOrThrow(pathColumn);
            while(cursor.moveToNext()) {
                String name=cursor.getString(title);
                if(name==null||name.trim().isEmpty()) name=cursor.getString(filename);
                if(name==null||name.trim().isEmpty()) name="未命名音频";
                String performer=cursor.getString(artist);
                if(performer==null || performer.equals("<unknown>")) performer="";
                long mediaId=cursor.getLong(id);
                String filePath=cursor.getString(path);
                if(Build.VERSION.SDK_INT<29 && filePath!=null) {
                    String lower=filePath.toLowerCase(Locale.ROOT);
                    int prefix=lower.indexOf("/storage/emulated/0/");
                    if(prefix>=0) filePath=filePath.substring(prefix+"/storage/emulated/0/".length());
                    else if(lower.startsWith("/sdcard/")) filePath=filePath.substring("/sdcard/".length());
                }
                String displayName=cursor.getString(filename);
                String identity=filePath==null?"":pathKey(filePath
                        +(Build.VERSION.SDK_INT>=29 && displayName!=null?displayName:""));
                result.add(new Track(mediaId,name,performer,cursor.getLong(duration),
                        ContentUris.withAppendedId(collection,mediaId).toString(),GLOBAL,identity));
            }
        }
        return result;
    }
    static List<Track> scanFolder(Context context,Uri tree) {
        DocumentFile root=DocumentFile.fromTreeUri(context,tree);
        if(root==null || !root.isDirectory()) throw new IllegalArgumentException("无法读取所选文件夹");
        ArrayList<Track> result=new ArrayList<>();
        ArrayDeque<DocumentFile> pending=new ArrayDeque<>(); pending.add(root);
        String source="folder:"+tree;
        int visited=0;
        while(!pending.isEmpty() && visited<20000 && result.size()<10000) {
            DocumentFile folder=pending.removeFirst();
            for(DocumentFile file:folder.listFiles()) {
                if(++visited>20000) break;
                if(file.isDirectory()) { pending.addLast(file); continue; }
                if(!file.isFile() || !isAudio(file.getName(),file.getType())) continue;
                MediaMetadataRetriever reader=new MediaMetadataRetriever();
                try {
                    reader.setDataSource(context,file.getUri());
                    long duration=Long.parseLong(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                    if(duration<MIN_DURATION_MS) continue;
                    String title=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                    if(title==null || title.trim().isEmpty()) title=withoutExtension(file.getName());
                    String artist=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    result.add(new Track(-1,title,artist==null?"":artist,duration,file.getUri().toString(),
                            source,documentPath(file.getUri())));
                } catch(Exception ignored) { /* Skip damaged or inaccessible files. */ }
                finally { try { reader.release(); } catch(Exception ignored) {} }
            }
        }
        return result;
    }
    private static String withoutExtension(String name) {
        if(name==null || name.trim().isEmpty()) return "未命名音频";
        int dot=name.lastIndexOf('.'); return dot>0?name.substring(0,dot):name;
    }
    private static boolean isAudio(String name,String mime) {
        if(mime!=null && mime.startsWith("audio/")) return true;
        if(name==null) return false;
        String lower=name.toLowerCase(Locale.ROOT);
        for(String suffix:new String[]{".mp3",".m4a",".aac",".wav",".flac",".ogg",".opus",".amr",".wma"})
            if(lower.endsWith(suffix)) return true;
        return false;
    }
}
