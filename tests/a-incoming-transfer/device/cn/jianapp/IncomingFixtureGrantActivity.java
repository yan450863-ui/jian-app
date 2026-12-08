package cn.jianapp;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;

/** Test APK owner grants only this run's synthetic trees to the same-signature host. */
public final class IncomingFixtureGrantActivity extends Activity {
    @Override public void onCreate(Bundle saved){super.onCreate(saved);Bundle response=new Bundle();
        try{
            String host="cn.jianapp.offline";
            if(getPackageManager().checkSignatures(getPackageName(),host)!=PackageManager.SIGNATURE_MATCH)throw new SecurityException();
            String run=getIntent().getStringExtra("run"),operation=getIntent().getStringExtra("operation");
            if(run==null||!run.matches("a[0-9a-f]{32}"))throw new IllegalArgumentException();
            if("play".equals(operation)){
                Uri media=Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4");
                response.putInt("fixtureUid",android.os.Process.myUid());
                grantUriPermission(host,media,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent open=new Intent(Intent.ACTION_VIEW).setClassName(host,"cn.jianapp.IncomingFileActivity$DirectPlay")
                        .setDataAndType(media,"video/mp4").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION);
                open.setClipData(ClipData.newRawUri("synthetic video",media));
                startActivity(open);
            }else if("setup".equals(operation)||operation.startsWith("ui-")){
                Bundle created=getContentResolver().call(Uri.parse("content://"+IncomingFixtureProvider.AUTHORITY),"a.setup",run,null);response.putAll(created);
                if("setup".equals(operation)){
                    for(String folder:new String[]{"src","dst","fail","same"}){
                        Uri tree=DocumentsContract.buildTreeDocumentUri(IncomingFixtureProvider.AUTHORITY,run+"/"+folder);
                        grantUriPermission(host,tree,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                    }
                    Uri single=DocumentsContract.buildDocumentUri(IncomingFixtureProvider.AUTHORITY,run+"/detached/verified.bin");
                    grantUriPermission(host,single,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                }
                else {
                    String file="ui-copy".equals(operation)?"copy.bin":"ui-move".equals(operation)?"move.bin":"ui-single".equals(operation)?"verified.bin":"ui-unsupported".equals(operation)?"readonly.bin":null;
                    if(file==null)throw new IllegalArgumentException();
                    Uri source=DocumentsContract.buildDocumentUri(IncomingFixtureProvider.AUTHORITY,run+"/src/"+file);
                    grantUriPermission(host,source,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Intent open=new Intent(Intent.ACTION_VIEW).setClassName(host,"cn.jianapp.IncomingFileActivity")
                            .setDataAndType(source,"application/octet-stream")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    open.setClipData(ClipData.newRawUri("synthetic",source));
                    startActivity(open);
                }
            }else if("inspect".equals(operation))response.putAll(getContentResolver().call(Uri.parse("content://"+IncomingFixtureProvider.AUTHORITY),"a.inspect",run,null));
            else if("cleanup".equals(operation))getContentResolver().call(Uri.parse("content://"+IncomingFixtureProvider.AUTHORITY),"a.cleanup",run,null);
            else throw new IllegalArgumentException();
            response.putString("run",run);response.putBoolean("ok",true);
        }catch(Exception e){response.putString("error",e.getClass().getSimpleName());}
        ResultReceiver callback=getIntent().getParcelableExtra("callback");if(callback!=null)callback.send(1,response);finish();
    }
}
