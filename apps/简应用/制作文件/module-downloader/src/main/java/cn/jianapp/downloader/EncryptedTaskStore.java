package cn.jianapp.downloader;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.*;

/** Encrypts the entire queue, including signed URLs, using a non-exportable app key. */
final class EncryptedTaskStore {
    private static final String ALIAS="jian.download.queue.v1";
    private final AtomicFile file;
    EncryptedTaskStore(Context c) {
        File directory = c.getNoBackupFilesDir();
        file = new AtomicFile(new File(directory, "download-queue.v2"));
        // Retire the previous list, while leaving files on disk.
        new AtomicFile(new File(directory, "download-queue.v1")).delete();
    }
    private SecretKey key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if(ks.containsAlias(ALIAS)) return (SecretKey)ks.getKey(ALIAS,null);
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    synchronized List<DownloadTask> read() throws IOException {
        if(!file.getBaseFile().exists()&&!new File(file.getBaseFile()+".bak").exists()) return new ArrayList<>();
        try {
            byte[] bytes=file.readFully();
            if(bytes.length<30 || bytes.length>8*1024*1024 || bytes[0]!=1) throw new IOException();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Arrays.copyOfRange(bytes,1,13)));
            cipher.updateAAD(ALIAS.getBytes(StandardCharsets.UTF_8));
            JSONArray array=new JSONArray(new String(cipher.doFinal(bytes,13,bytes.length-13),StandardCharsets.UTF_8));
            if(array.length()>1000) throw new IOException();
            List<DownloadTask> tasks=new ArrayList<>();
            for(int i=0;i<array.length();i++) {
                JSONObject o=array.getJSONObject(i); DownloadTask t=new DownloadTask();
                t.id=o.getString("id"); if(!t.id.matches("[a-f0-9-]{36}"))throw new IOException();
                t.name=o.getString("name");t.mime=o.getString("mime");t.error=o.optString("error");
                t.state=DownloadTask.State.valueOf(o.getString("state"));
                t.done=o.getLong("done");t.total=o.getLong("total");t.created=o.getLong("created");t.hls=o.getBoolean("hls");
                t.source=o.getString("source");t.requestedName=o.optString("requestedName");t.resultPath=o.optString("resultPath");
                t.convertedPath=o.optString("convertedPath");t.externalId=o.optString("externalId");t.cancelPending=o.optBoolean("cancelPending");
                t.destination=o.optString("destination");t.documentUri=o.optString("documentUri");t.documentVersion=o.optString("documentVersion");
                t.publicOnly=o.has("publicOnly")&&o.getBoolean("publicOnly");
                t.background=o.optBoolean("background");t.everStarted=o.optBoolean("everStarted");
                if(t.background&&!t.publicOnly)throw new IOException();
                JSONObject h=o.getJSONObject("headers");Iterator<String> names=h.keys();
                while(names.hasNext()){String n=names.next();t.headers.put(n,h.getString(n));}
                tasks.add(t);
            }
            return tasks;
        } catch(Exception e) { throw new IOException("下载记录无法解密或已损坏；原文件已保留，请勿清除应用数据。",e); }
    }
    synchronized void write(Collection<DownloadTask> tasks) throws IOException {
        FileOutputStream stream=null;
        try {
            JSONArray array=new JSONArray();
            for(DownloadTask t:tasks) {
                JSONObject o=new JSONObject();o.put("id",t.id);o.put("name",t.name);o.put("mime",t.mime);
                o.put("error",t.error);o.put("state",t.state.name());o.put("done",t.done);o.put("total",t.total);
                o.put("created",t.created);o.put("hls",t.hls);o.put("source",t.source);o.put("requestedName",t.requestedName);
                o.put("resultPath",t.resultPath);o.put("convertedPath",t.convertedPath);o.put("externalId",t.externalId);
                o.put("destination",t.destination);o.put("documentUri",t.documentUri);o.put("documentVersion",t.documentVersion);
                o.put("cancelPending",t.cancelPending);o.put("publicOnly",t.publicOnly);o.put("headers",new JSONObject(t.headers));array.put(o);
                o.put("background",t.background);o.put("everStarted",t.everStarted);
            }
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
            cipher.updateAAD(ALIAS.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted=cipher.doFinal(array.toString().getBytes(StandardCharsets.UTF_8));
            if(encrypted.length+13>8*1024*1024)throw new IOException("下载记录容量已达上限");
            stream=file.startWrite();stream.write(1);stream.write(cipher.getIV());stream.write(encrypted);file.finishWrite(stream);
        }catch(Exception e){if(stream!=null)file.failWrite(stream);throw new IOException("无法保存下载记录，请检查手机剩余空间。",e);}
    }
}
