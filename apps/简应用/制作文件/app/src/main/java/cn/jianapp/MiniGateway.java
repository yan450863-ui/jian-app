// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.app.PendingIntent;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Build;
import java.io.*;
import java.util.*;
import org.json.*;

/** schema 3 package boundary. It deliberately has no executable or UI side effects. */
final class MiniGateway {
    private static Bundle out(String code){ Bundle b=new Bundle(); b.putInt("schemaVersion",3); b.putString("code",code); return b; }
    static Bundle call(Context c,String method,String arg,Bundle extras) {
        try {
            MiniStore store=new MiniStore(c);
            if("capabilities".equals(method)) { Bundle b=out("ok"); b.putStringArrayList("capabilities",new ArrayList<>(MiniPackage.CAPS)); b.putInt("maxPackageBytes",MiniPackage.MAX); b.putInt("maxExpandedBytes",MiniPackage.EXPANDED); b.putInt("maxFiles",MiniPackage.FILES); b.putBoolean("preview",false); b.putBoolean("stream",true); return b; }
            if("list3".equals(method)) { if(arg!=null||extras!=null)return out("invalid_request"); JSONArray a=new JSONArray(); for(MiniStore.Record r:store.list()) a.put(new JSONObject().put("id",r.info.id).put("name",r.info.name).put("version",r.version).put("dataVersion",r.info.dataVersion).put("category",r.info.category).put("source",r.source)); Bundle b=out("ok");b.putString("modules",a.toString());return b; }
            if("inspect3".equals(method)) { if(!PersonalModule.validId(arg)||extras!=null)return out("invalid_request"); MiniStore.Record r=store.get(arg);if(r==null)return out("not_found");Bundle b=out("ok");b.putString("manifest",r.info.json);b.putString("sha256",r.hash);b.putString("source",r.source);b.putInt("version",r.version);return b; }
            if("check3".equals(method)) { if(extras==null)return out("invalid_request"); MiniPackage p=stage(c,extras);Bundle b=out("ok");b.putString("manifest",p.info.json);b.putString("sha256",p.hash);b.putInt("version",p.info.version);p.close();return b; }
            if("preview3".equals(method)) { if(extras==null)return out("invalid_request"); MiniPackage p=stage(c,extras); File dir=MiniPackage.directory(c); File preview=new File(dir,"preview-"+UUID.randomUUID()+".jianapp"); java.nio.file.Files.move(p.file.toPath(),preview.toPath()); Bundle o=null; if(Build.VERSION.SDK_INT>=35)o=ActivityOptions.makeBasic().setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle(); Intent i=MiniPackageRunActivity.previewIntent(c,preview.getAbsolutePath(),p.info.id,p.info.entry); Bundle b=out("ok"); b.putString("runId",UUID.randomUUID().toString()); b.putParcelable("launch",PendingIntent.getActivity(c,(int)System.nanoTime(),i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT,o)); return b; }
            if("install3".equals(method)) { if(extras==null||!PersonalModule.validId(arg))return out("invalid_request"); boolean confirmed=extras.getBoolean("confirmed",false);int expected=extras.getInt("expectedVersion",-1);MiniPackage p=stage(c,extras); if(!p.info.id.equals(arg)){p.close();return out("invalid_request");} try{MiniStore.Record r=store.install(p,"sugardot",expected,confirmed);Bundle b=out(r.hash.equals(p.hash)&&r.version==p.info.version&&r.file.exists()&&expected==r.version-1?"ok":"already_saved");b.putString("id",r.info.id);b.putString("name",r.info.name);b.putString("sha256",r.hash);b.putInt("version",r.version);b.putInt("dataVersion",r.info.dataVersion);return b;}finally{p.close();} }
            if("export3".equals(method)) { if(!PersonalModule.validId(arg)||extras!=null)return out("invalid_request");MiniStore.Record r=store.get(arg);if(r==null)return out("not_found");ParcelFileDescriptor p=ParcelFileDescriptor.open(r.file,ParcelFileDescriptor.MODE_READ_ONLY);Bundle b=out("ok");b.putParcelable("package",p);b.putString("sha256",r.hash);b.putLong("size",r.file.length());return b; }
            if("open3".equals(method)) { if(!PersonalModule.validId(arg)||extras!=null)return out("invalid_request");MiniStore.Record r=store.get(arg);if(r==null)return out("not_found");String runId=UUID.randomUUID().toString();Intent i=MiniPackageRunActivity.intent(c,arg);Bundle o=null;if(Build.VERSION.SDK_INT>=35)o=ActivityOptions.makeBasic().setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle();Bundle b=out("ok");b.putString("runId",runId);b.putParcelable("launch",PendingIntent.getActivity(c,runId.hashCode(),i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT,o));return b; }
            return out("unsupported_method");
        } catch (MiniPackage.Failure e) { Bundle b=out(e.code);b.putString("detail",e.getMessage());return b; }
          catch (MiniStore.Conflict e) { Bundle b=out("version_conflict");b.putString("detail",e.getMessage());return b; }
          catch (Exception e) { Bundle b=out("storage_error");b.putString("detail",e.getMessage());return b; }
    }
    private static MiniPackage stage(Context c,Bundle extras)throws Exception{
        ParcelFileDescriptor p=extras.getParcelable("package");if(p==null)return bad("缺少工程文件");String hash=extras.getString("sha256");try(FileInputStream in=new FileInputStream(p.getFileDescriptor())){return MiniPackage.stage(c,in,hash);}finally{p.close();}
    }
    private static MiniPackage bad(String s)throws MiniPackage.Failure{throw new MiniPackage.Failure("invalid_request",s);}
}
