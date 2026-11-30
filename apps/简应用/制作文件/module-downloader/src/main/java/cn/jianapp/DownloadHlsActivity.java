package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import cn.jianapp.downloader.Downloads;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local-only bridge to the existing engine-video converter; never passes remote URLs to FFmpeg. */
public final class DownloadHlsActivity extends Activity {
    private static final AtomicBoolean CONVERTING=new AtomicBoolean();
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Downloads downloads;
    private String id;
    private boolean busy;
    private Context theme;
    private TextView status,start;
    private LinearLayout resultActions;
    private LinearProgressIndicator progress;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);downloads=Downloads.get(this);id=getIntent().getStringExtra("taskId");
        theme=DownloadUi.theme(this);
        LinearLayout page=ToolUi.page(this,"合并下载视频");
        var task=downloads.get(id);
        if(task!=null&&task.name!=null&&!task.name.isEmpty()){
            LinearLayout fileCard=DownloadUi.container(this);
            TextView name=DownloadUi.heading(this,task.name,16);
            name.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
            ToolUi.add(this,fileCard,name,0);
            ToolUi.add(this,page,fileCard,0);
        }
        status=ToolUi.subtitle(this,"");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this,page,status,8);
        progress=DownloadUi.progress(theme,100,"合并进度");
        progress.setVisibility(View.GONE);
        ToolUi.add(this,page,progress,8);
        start=DownloadUi.action(theme,"合并为 MP4","video",true,this::convert);
        ToolUi.add(this,page,start,16);
        resultActions=new LinearLayout(this);
        resultActions.setOrientation(LinearLayout.VERTICAL);
        resultActions.setVisibility(View.GONE);
        ToolUi.add(this,resultActions,DownloadUi.action(theme,"播放","play",true,()->downloads.openResult(this,id)),0);
        ToolUi.add(this,resultActions,DownloadUi.action(theme,"另存为","save",false,()->{
            if(downloads.hasConverted(id))downloads.exportResult(this,id);
            else DownloadUi.status(status,"MP4 文件已不可用。",ToolUi.ERROR);
        }),8);
        ToolUi.add(this,page,resultActions,16);
        if(downloads.hasConverted(id))showResult();
        else if(task==null){
            start.setVisibility(View.GONE);
            DownloadUi.status(status,"下载任务已不可用，请返回任务列表。",ToolUi.ERROR);
        }else if(state!=null&&state.getBoolean("busy"))
            DownloadUi.status(status,"上次转换已中断，下载片段仍保留。",ToolUi.WARNING);
        else DownloadUi.status(status,"等待合并",ToolUi.WARNING);
    }

    private void showResult(){
        DownloadUi.status(status,"MP4 已生成",ToolUi.SUCCESS);
        start.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        resultActions.setVisibility(View.VISIBLE);
    }
    private void convert(){
        if(busy)return;
        if(!ModuleDataStore.installed(this,"video")&&!ModuleDataStore.installed(this,"bili")){
            DownloadUi.dialog(theme).setTitle("需要视频转换数据包").setMessage("下载片段已保存。请先导入视频转 MP4 或 B 站数据包中的转换引擎。")
                .setNegativeButton("稍后",null).setPositiveButton("模块管理",(d,w)->startActivity(new Intent().setClassName(this,"cn.jianapp.ModuleManagerActivity"))).show();return;
        }
        if(ModuleRuntime.needsRestart("video")){ModuleRuntime.requestRestart(this);return;}
        if(!CONVERTING.compareAndSet(false,true)){
            DownloadUi.status(status,"已有视频在转换，请稍后重试。",ToolUi.WARNING);return;
        }
        busy=true;cancelled.set(false);start.setVisibility(View.GONE);
        DownloadUi.status(status,"正在检查下载片段…",JianV3.DOWNLOAD_INK);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        progress.setVisibility(View.VISIBLE);progress.setIndeterminate(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ModuleRuntime.enter("video");ModuleRuntime.enter("bili");
        worker.execute(()->{
            File dir=null;boolean success=false;
            try{
                downloads.beginConversion(id,cancelled);
                File playlist=downloads.hlsPlaylist(id),base=playlist.getParentFile().getCanonicalFile();
                LocalHls.Source source=new LocalHls.Source(){
                    private File resolve(String name)throws IOException {
                        File f=new File(base,name).getCanonicalFile();
                        if(!f.getPath().startsWith(base.getPath()+File.separator)||!f.isFile())throw new IOException("片段不可用");return f;
                    }
                    public InputStream open(String path)throws IOException{return new FileInputStream(resolve(path));}
                    public long size(String path)throws IOException{return resolve(path).length();}
                };
                LocalHls.Plan plan=LocalHls.inspect(source,"index.m3u8",cancelled);
                dir=downloads.conversionDirectory(id);if(dir.exists())HlsConverter.clean(dir);
                if(!dir.mkdirs()&&!dir.isDirectory())throw new IOException();
                HlsConverter.convert(source,plan,dir,cancelled,(text,percent)->runOnUiThread(()->{
                    if(!isFinishing()&&!isDestroyed()){
                        DownloadUi.status(status,text,JianV3.DOWNLOAD_INK);
                        progress.setProgressCompat(percent,false);
                    }
                }));
                LocalHls.check(cancelled);downloads.converted(id,new File(dir,"output.mp4"));success=true;
                File[] staged=dir.listFiles();if(staged!=null)for(File f:staged)if(f.isFile()&&!f.getName().equals("output.mp4"))f.delete();
            }catch(Exception|LinkageError ignored){
                // Existing engine receives only local generated names, never origin URLs/credentials.
            }finally{
                if(!success&&dir!=null)HlsConverter.clean(dir);
                downloads.endConversion(id);
                ModuleRuntime.leave("bili");ModuleRuntime.leave("video");boolean completed=success;
                CONVERTING.set(false);
                runOnUiThread(()->{busy=false;if(!isFinishing()&&!isDestroyed()){
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                    if(completed) showResult();
                    else {
                        progress.setVisibility(View.GONE);start.setVisibility(View.VISIBLE);
                        DownloadUi.status(status,cancelled.get()?"已取消，下载片段仍保留。":"转换失败，请检查片段、引擎和剩余空间。",
                                cancelled.get()?ToolUi.WARNING:ToolUi.ERROR);
                    }
                }});
            }
        });
    }
    @Override public void onBackPressed(){if(!busy){super.onBackPressed();return;}
        DownloadUi.danger(DownloadUi.dialog(theme).setTitle("正在转换").setMessage("停止转换后，下载片段仍会保留。")
                .setNegativeButton("继续转换",null).setPositiveButton("停止并返回",(d,w)->{cancelled.set(true);finish();}).show(),
                DialogInterface.BUTTON_POSITIVE);}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putBoolean("busy",busy);}
    @Override protected void onDestroy(){cancelled.set(true);worker.shutdown();super.onDestroy();}
}
