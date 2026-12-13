// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** Immutable package store. Metadata is small and package bytes are never rewritten in place. */
final class MiniStore {
    static final Object LOCK = new Object();
    static final class Conflict extends IOException { Conflict(String s) { super(s); } }
    static final class Record {
        final MiniPackage.Info info; final String hash, source; final int version;
        final File file; Record(MiniPackage.Info i, String h, String s, int v, File f) { info=i; hash=h; source=s; version=v; file=f; }
    }
    private final Context context; private final File root, meta;
    MiniStore(Context c) { context=c.getApplicationContext(); root=new File(context.getNoBackupFilesDir(),"mini-v3/packages"); meta=new File(root,"index.json"); }
    private void ensure() throws IOException { if (!root.isDirectory()&&!root.mkdirs()&&!root.isDirectory()) throw new IOException("无法建立小应用目录"); }
    List<Record> list() throws IOException { synchronized(LOCK) { ensure(); ArrayList<Record> out=new ArrayList<>(); JSONObject all=read(); JSONArray a=all.optJSONArray("items"); if(a==null)return out; for(int i=0;i<a.length();i++){ JSONObject x=a.optJSONObject(i); if(x==null)continue; File f=new File(root,x.optString("file")); if(!f.isFile())continue; try{ MiniPackage.Info info=new MiniPackage.Info(x.getString("manifest")); out.add(new Record(info,x.getString("hash"),x.optString("source","share"),x.getInt("version"),f)); }catch(Exception ignored){} } return out; } }
    Record get(String id) throws IOException { for(Record r:list())if(r.info.id.equals(id))return r; return null; }
    Record install(MiniPackage p, String source, int expected, boolean confirmed) throws Exception {
        if(!confirmed) throw new MiniPackage.Failure("confirmation_required","需要用户确认同一份安装包");
        synchronized(LOCK){ ensure(); Record old=get(p.info.id); if(old!=null&&old.hash.equals(p.hash))return old; int have=old==null?0:old.version; if(expected!=have||p.info.version!=have+1)throw new Conflict("版本已变化，请重新检查"); if(old!=null&&!old.source.equals(source))throw new Conflict("同一标识来自不同来源");
            File target=new File(root,p.info.id+"-"+p.info.version+"-"+p.hash.substring(0,12)+".jianapp"); Files.copy(p.file.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING); JSONObject all=read(); JSONArray a=all.optJSONArray("items"); if(a==null)a=new JSONArray(); JSONArray n=new JSONArray(); for(int i=0;i<a.length();i++){JSONObject x=a.optJSONObject(i);if(x!=null&&!p.info.id.equals(x.optString("id")))n.put(x);} JSONObject x=new JSONObject().put("id",p.info.id).put("name",p.info.name).put("version",p.info.version).put("dataVersion",p.info.dataVersion).put("manifest",p.info.json).put("hash",p.hash).put("source",source).put("file",target.getName()); n.put(x); all.put("items",n); write(all); if(old!=null&&old.file.exists()&&!old.file.equals(target))old.file.delete(); return new Record(p.info,p.hash,source,p.info.version,target); }
    }
    File packageFile(String id) throws IOException { Record r=get(id); return r==null?null:r.file; }
    private JSONObject read(){ if(!meta.isFile())return new JSONObject(); try(FileInputStream in=new FileInputStream(meta)){return new JSONObject(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));}catch(Exception e){return new JSONObject();} }
    private void write(JSONObject o)throws IOException{ AtomicFile af=new AtomicFile(meta); FileOutputStream out=af.startWrite(); try{out.write(o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));out.getFD().sync();af.finishWrite(out);}catch(IOException e){af.failWrite(out);throw e;} }
}
