package cn.jianapp;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import cn.jianapp.downloader.core.DownloadFileNames;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Real UI and loopback metadata; no user downloads or files. */
public final class DownloadIncomingUiRunner extends Instrumentation {
    private Activity current;private StringBuilder log=new StringBuilder();private int checks;
    public void onCreate(Bundle args){super.onCreate(args);start();}
    public void onStart(){Bundle result=new Bundle();boolean passed=false;
        try(ServerSocket server=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))){
            Thread worker=new Thread(()->{while(!server.isClosed())try(Socket peer=server.accept()){
                BufferedReader reader=new BufferedReader(new InputStreamReader(peer.getInputStream()));String first=reader.readLine(),line;
                while((line=reader.readLine())!=null&&!line.isEmpty()){}
                String header=first!=null&&first.contains("/named?")?"Content-Disposition: attachment; filename*=UTF-8''%E6%8A%A5%E5%91%8A.zip\r\n":"";
                peer.getOutputStream().write(("HTTP/1.1 200 OK\r\n"+header+"Content-Type: application/octet-stream\r\nContent-Length: 1\r\nConnection: close\r\n\r\nx").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }catch(IOException ended){}},"metadata-fixture");worker.setDaemon(true);worker.start();
            String base="http://127.0.0.1:"+server.getLocalPort();
            check(DownloadFileNames.suggestion(null,URI.create(base+"/endpoint"))==null,"bare endpoint is not a filename match");
            check("archive.zip".equals(DownloadFileNames.suggestion(null,URI.create(base+"/archive.zip?token=hidden"))),"URL filename excludes query parameters");
            current=startActivitySync(new Intent(getTargetContext(),DownloadShareActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(base+"/named?token="+"a".repeat(2200))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(()->find(current.getWindow().getDecorView(),"报告.zip")!=null,"server filename automatically suggested");
            EditText input=(EditText)field(current,"nameInput");check(onUi(()->input.length()==0),"suggestion does not overwrite input");
            runOnMainSync(()->find(current.getWindow().getDecorView(),"填入").performClick());
            check(onUi(()->"报告.zip".contentEquals(input.getText())),"one tap fills suggested filename");
            check(onUi(()->{HorizontalScrollView scroll=findScroll(current.getWindow().getDecorView());TextView text=(TextView)scroll.getChildAt(0);return text.getLineCount()==1&&text.getWidth()>scroll.getWidth();}),"long URL is one horizontally scrollable line");
            screenshot("download-suggestion.png");runOnMainSync(current::finish);
            current=startActivitySync(new Intent(getTargetContext(),DownloadShareActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(base+"/endpoint")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(()->find(current.getWindow().getDecorView(),"未找到文件名，可手动填写")!=null,"missing filename has explicit empty state");runOnMainSync(current::finish);
            for(String mime:List.of("text/plain","image/png","application/pdf","application/octet-stream")){
                Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://fixture/item"),mime).addCategory(Intent.CATEGORY_DEFAULT).setPackage(getTargetContext().getPackageName());
                List<android.content.pm.ResolveInfo> entries=getTargetContext().getPackageManager().queryIntentActivities(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
                check(entries.size()==1&&entries.get(0).activityInfo.name.equals(IncomingFileActivity.class.getName()),"single external file entry for "+mime);
            }
            for(String mime:List.of("video/mp4","audio/mpeg")){
                Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://fixture/item"),mime).addCategory(Intent.CATEGORY_DEFAULT).setPackage(getTargetContext().getPackageName());
                List<android.content.pm.ResolveInfo> entries=getTargetContext().getPackageManager().queryIntentActivities(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
                check(entries.size()==2&&entries.stream().anyMatch(entry->entry.activityInfo.name.equals(IncomingFileActivity.DirectPlay.class.getName())
                        &&"简应用·直接播放".contentEquals(entry.loadLabel(getTargetContext().getPackageManager()))),"media chooser exposes named direct playback for "+mime);
            }
            Intent share=new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(getTargetContext().getPackageName());
            check(getTargetContext().getPackageManager().queryIntentActivities(share,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).size()==1,"text share has one application entry");
            current=startActivitySync(new Intent(getTargetContext(),IncomingFileActivity.class).setAction(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://cn.jianapp.markdown.test.fixture/alpha.md"),"text/markdown").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION));
            await(()->Boolean.TRUE.equals(field(current,"inspected")),"external file metadata read");
            check(onUi(()->((TextView)field(current,"metadata")).getText().toString().contains("修改时间：")),"metadata contains size and modification time");
            check(onUi(()->find(current.getWindow().getDecorView(),"打开文件管理器")==null&&find(current.getWindow().getDecorView(),"回到首页")==null),"redundant navigation removed");
            check(onUi(()->find(current.getWindow().getDecorView(),"打开与处理")!=null&&find(current.getWindow().getDecorView(),"授权公共文件访问")!=null),"grouped actions and optional permission entry present");
            screenshot("incoming-actions.png");passed=true;
        }catch(Throwable failure){log.append("FAIL ").append(android.util.Log.getStackTraceString(failure));}
        finally{if(current!=null)runOnMainSync(current::finish);result.putString("stream",log+(passed?"PASS ":"FAIL ")+checks+" download/incoming UI checks\n");finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);}
    }
    private Object field(Object target,String name){try{java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);}catch(Exception e){throw new AssertionError(e);}}
    private View find(View root,String text){if(root instanceof TextView&&text.contentEquals(((TextView)root).getText())&&root.getVisibility()==View.VISIBLE)return root;if(root instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){View result=find(group.getChildAt(i),text);if(result!=null)return result;}return null;}
    private HorizontalScrollView findScroll(View root){if(root instanceof HorizontalScrollView)return (HorizontalScrollView)root;if(root instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){HorizontalScrollView result=findScroll(group.getChildAt(i));if(result!=null)return result;}return null;}
    private boolean onUi(BooleanSupplier p){AtomicBoolean b=new AtomicBoolean();runOnMainSync(()->b.set(p.getAsBoolean()));return b.get();}
    private void await(BooleanSupplier p,String label){long end=SystemClock.elapsedRealtime()+12000;while(SystemClock.elapsedRealtime()<end){if(onUi(p)){check(true,label);return;}SystemClock.sleep(100);}check(false,label);}
    private void check(boolean condition,String label){if(!condition)throw new AssertionError(label);checks++;log.append("PASS ").append(label).append('\n');}
    private void screenshot(String name)throws Exception{waitForIdleSync();SystemClock.sleep(400);File dir=new File(getTargetContext().getFilesDir(),"incoming-ui-evidence");dir.mkdirs();try(OutputStream out=new FileOutputStream(new File(dir,name))){getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);}}
}
