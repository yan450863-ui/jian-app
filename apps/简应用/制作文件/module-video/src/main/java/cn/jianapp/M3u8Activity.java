package cn.jianapp;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class M3u8Activity extends Activity {
    private static final int PICK_FOLDER=61,SAVE_MP4=62;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private Uri tree;
    private HlsFolder folder;
    private String playlist;
    private LocalHls.Plan plan;
    private boolean busy,awaitingSave;
    private TextView folderButton,listButton,convertButton,cancelButton,selection,status;
    private LinearProgressIndicator progress;
    private long lastProgress;

    @Override public void onCreate(Bundle state){
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        buildUi();
        File[] leftovers=getCacheDir().listFiles();
        String activePrefix="hls-job-"+android.os.Process.myPid()+"-";
        if(leftovers!=null)for(File d:leftovers)if(d.isDirectory()&&d.getName().startsWith("hls-job-")&&!d.getName().startsWith(activePrefix))HlsConverter.clean(d);
        if(state!=null){
            String uri=state.getString("tree");playlist=state.getString("playlist");awaitingSave=state.getBoolean("awaitingSave");
            if(uri!=null)tree=Uri.parse(uri);
            if(tree!=null&&!awaitingSave)loadFolder(playlist);
            if(state.getBoolean("busy"))Toast.makeText(this,"上次处理已中断，请重试并检查保存位置有无未完成文件。",Toast.LENGTH_LONG).show();
        }
    }
    private void buildUi(){
        LinearLayout page=ToolUi.page(this,"M3U8 合并");
        LinearLayout source=new LinearLayout(this);
        source.setGravity(Gravity.CENTER_VERTICAL);
        source.setPadding(ToolUi.dp(this,8),ToolUi.dp(this,8),ToolUi.dp(this,8),ToolUi.dp(this,8));
        source.setBackground(ToolUi.shape(this,JianV3.VIDEO_FILL,24,0));
        folderButton=button("选择视频文件夹",false,"folder");
        folderButton.setOnClickListener(v->{
            Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,tree==null
                    ?Uri.parse("content://com.android.externalstorage.documents/document/primary%3AMovies")
                    :DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree)));
            try{startActivityForResult(intent,PICK_FOLDER);}catch(ActivityNotFoundException e){error("未找到系统文件夹选择窗口，请检查手机的“文件”应用。");}
        });
        source.addView(folderButton,new LinearLayout.LayoutParams(0,-2,1));
        source.addView(JianV3.cube(this,JianV3.VIDEO_INK,false),
                new LinearLayout.LayoutParams(ToolUi.dp(this,56),ToolUi.dp(this,56)));
        ToolUi.add(this,page,source,0);
        listButton=button("选择 M3U8 清单",false,"list");listButton.setOnClickListener(v->choosePlaylist());ToolUi.add(this,page,listButton,12);
        selection=ToolUi.text(this,"",14);
        selection.setVisibility(View.GONE);
        ToolUi.add(this,page,selection,8);
        convertButton=button("合并为 MP4",true,"save");convertButton.setOnClickListener(v->chooseOutput());ToolUi.add(this,page,convertButton,16);
        status=ToolUi.subtitle(this,"");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this,page,status,12);
        showStatus(null,ToolUi.MUTED);
        progress=new LinearProgressIndicator(this);
        progress.setMax(100);
        progress.setIndicatorColor(JianV3.VIDEO_INK);
        progress.setTrackColor(JianV3.VIDEO_FILL);
        ToolUi.add(this,page,progress,8);
        cancelButton=button("取消处理",false,"close");cancelButton.setOnClickListener(v->cancel());ToolUi.add(this,page,cancelButton,8);
        setBusy(false);
    }
    private void loadFolder(String restore){
        if(busy||tree==null)return;
        folder=null;plan=null;selection.setVisibility(View.GONE);setBusy(true);showStatus("正在查找本地清单…",ToolUi.WARNING);
        Uri selected=tree;
        worker.execute(()->{
            try{
                HlsFolder loaded=new HlsFolder(getContentResolver(),selected,cancelled);
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    folder=loaded;setBusy(false);
                    showStatus("找到 "+loaded.playlists.size()+" 个清单",ToolUi.MUTED);
                    if(restore!=null&&loaded.playlists.contains(restore))inspect(restore);
                    else if(loaded.playlists.size()==1)inspect(loaded.playlists.get(0));
                    else choosePlaylist();
                });
            }catch(Exception e){failed(e);}
        });
    }
    private void choosePlaylist(){
        if(folder==null||busy)return;
        new MaterialAlertDialogBuilder(this).setTitle("选择 M3U8 清单")
                .setItems(folder.playlists.toArray(new String[0]),(d,which)->inspect(folder.playlists.get(which)))
                .setNegativeButton("取消",null).show();
    }
    private void inspect(String path){
        plan=null;playlist=path;selection.setText(path);selection.setTextColor(ToolUi.BLUE);selection.setVisibility(View.VISIBLE);
        setBusy(true);showStatus("正在检查片段与密钥…",ToolUi.WARNING);
        worker.execute(()->{
            try{
                LocalHls.Plan checked=LocalHls.inspect(folder,path,cancelled);
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    plan=checked;setBusy(false);
                    long seconds=Math.round(checked.seconds);
                    selection.setText(path+"\n"+checked.segments+" 个片段 · "+(seconds/60)+" 分 "+(seconds%60)+" 秒\n"+
                            (checked.bytes<0?"文件大小由保存位置提供":"视频文件约 "+size(checked.bytes)));
                    showStatus(null,ToolUi.MUTED);
                });
            }catch(Exception e){failed(e);}
        });
    }
    private void chooseOutput(){
        if(tree==null||playlist==null||plan==null||busy)return;
        String name=playlist.substring(playlist.lastIndexOf('/')+1).replaceFirst("(?i)\\.m3u8$","")+".mp4";
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/mp4")
                .putExtra(Intent.EXTRA_TITLE,name).putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        try{awaitingSave=true;startActivityForResult(intent,SAVE_MP4);}catch(ActivityNotFoundException e){awaitingSave=false;error("未找到系统保存窗口。");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK_FOLDER&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            Uri old=tree;tree=data.getData();playlist=null;plan=null;
            try{getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            if(old!=null&&!old.equals(tree))try{getContentResolver().releasePersistableUriPermission(old,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            loadFolder(null);
        }else if(request==SAVE_MP4){
            awaitingSave=false;
            if(result==RESULT_OK&&data!=null&&data.getData()!=null&&tree!=null&&playlist!=null){
                Uri destination=data.getData(),inputTree=tree;String path=playlist;
                setBusy(true);showStatus("正在准备转换…",ToolUi.WARNING);
                worker.execute(()->export(inputTree,path,destination));
            }else if(tree!=null&&folder==null)loadFolder(playlist);
        }
    }
    private void export(Uri inputTree,String path,Uri destination){
        File dir=new File(getCacheDir(),"hls-job-"+android.os.Process.myPid()+"-"+UUID.randomUUID());
        boolean success=false,removed=true;String failure=null;
        try{
            if(!dir.mkdir())throw new IOException("无法建立临时文件夹，请检查手机空间。");
            HlsFolder current=new HlsFolder(getContentResolver(),inputTree,cancelled);
            LocalHls.Plan checked=LocalHls.inspect(current,path,cancelled);
            HlsConverter.convert(current,checked,dir,cancelled,this::report);
            File output=new File(dir,"output.mp4");
            try(InputStream in=new FileInputStream(output);OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                if(out==null)throw new IOException("无法写入保存位置。");
                byte[] buffer=new byte[128*1024];long written=0;int n;
                while((n=in.read(buffer))!=-1){LocalHls.check(cancelled);out.write(buffer,0,n);written+=n;report("正在保存 MP4…",87+(int)(written*12.0/output.length()));}
            }
            LocalHls.check(cancelled);success=true;
        }catch(CancellationException e){failure="已取消转换";}
        catch(Exception|LinkageError e){failure=e.getMessage();if(failure==null)failure="转换失败，请检查视频文件与可用空间。";}
        finally{
            HlsConverter.clean(dir);
            if(!success)try{removed=DocumentsContract.deleteDocument(getContentResolver(),destination);}catch(Exception ignored){removed=false;}
        }
        String message=failure;boolean complete=success,cleaned=removed;
        runOnUiThread(()->{
            if(isDestroyed())return;
            setBusy(false);
            if(complete){
                showStatus("MP4 已保存",ToolUi.SUCCESS);
                new MaterialAlertDialogBuilder(this).setTitle("转换完成")
                        .setPositiveButton("完成",null).setNeutralButton("播放",(d,w)->play(destination)).show();
            }else{
                String result=message+(cleaned?"":"\n请手动删除保存位置中的未完成文件。");
                if(!cancelled.get()||!cleaned)error(result);
                else showStatus(result,ToolUi.MUTED);
            }
        });
    }
    private void play(Uri uri){
        Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("MP4",uri));
        try{startActivity(intent);}catch(ActivityNotFoundException e){error("未找到视频播放器，MP4 已保存，可以在文件管理器中打开。");}
    }
    private synchronized void report(String message,int percent){
        long now=SystemClock.elapsedRealtime();if(now-lastProgress<150)return;lastProgress=now;
        runOnUiThread(()->{if(!isDestroyed()&&busy&&!cancelled.get()){
            showStatus(message+(percent>=0?" "+percent+"%":""),ToolUi.MUTED);
            progress.setIndeterminate(percent<0);
            if(percent>=0)progress.setProgressCompat(percent,false);
        }});
    }
    private void failed(Exception e){runOnUiThread(()->{
        if(isDestroyed())return;setBusy(false);
        if(e instanceof CancellationException){showStatus("已取消处理",ToolUi.MUTED);return;}
        error(TextUtils.isEmpty(e.getMessage())?"无法读取视频，请重新选择文件夹。":e.getMessage());
    });}
    private void setBusy(boolean value){
        busy=value;if(value){cancelled.set(false);lastProgress=0;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        folderButton.setEnabled(!value);listButton.setEnabled(!value&&folder!=null);convertButton.setEnabled(!value&&plan!=null);
        cancelButton.setVisibility(value?View.VISIBLE:View.GONE);cancelButton.setEnabled(value);
        progress.setIndeterminate(value);
        progress.setVisibility(value?View.VISIBLE:View.GONE);
    }
    private void cancel(){cancelled.set(true);cancelButton.setEnabled(false);showStatus("正在取消…",ToolUi.WARNING);}
    @Override public void onBackPressed(){if(!busy){super.onBackPressed();return;}new MaterialAlertDialogBuilder(this).setTitle("是否取消当前处理？").setNegativeButton("继续处理",null).setPositiveButton("取消处理",(d,w)->cancel()).show();}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(tree!=null)state.putString("tree",tree.toString());state.putString("playlist",playlist);state.putBoolean("awaitingSave",awaitingSave);state.putBoolean("busy",busy);}
    @Override protected void onDestroy(){cancelled.set(true);worker.shutdown();super.onDestroy();}
    private void error(String message){
        showStatus(message,ToolUi.ERROR);
        status.post(()->{
            if(!isDestroyed()&&TextUtils.equals(status.getText(),message)){
                android.graphics.Rect bounds=new android.graphics.Rect();
                status.getDrawingRect(bounds);
                status.requestRectangleOnScreen(bounds);
            }
        });
    }
    private static String size(long n){return String.format(Locale.CHINA,n>=1073741824?"%.2f GB":"%.1f MB",n/(n>=1073741824?1073741824.0:1048576.0));}
    private void showStatus(String message,int color){
        if(!TextUtils.equals(status.getText(),message))status.setText(message);
        status.setTextColor(color);
        status.setVisibility(TextUtils.isEmpty(message)?View.GONE:View.VISIBLE);
    }
    private MaterialButton button(String title,boolean main,String icon){
        int style=main?com.google.android.material.R.attr.materialButtonStyle:androidx.appcompat.R.attr.borderlessButtonStyle;
        MaterialButton button=new MaterialButton(this,null,style);
        button.setText(title);
        button.setIconResource(AppIcons.resource(icon));
        button.setMinimumWidth(ToolUi.dp(this,48));
        button.setMinimumHeight(ToolUi.dp(this,48));
        if(main)button.setBackgroundTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{ToolUi.DISABLED_BG,JianV3.VIDEO_INK}));
        int foreground=main?ToolUi.SURFACE:JianV3.VIDEO_INK;
        button.setTextColor(ToolUi.stateColors(foreground,foreground));
        button.setIconTint(ToolUi.stateColors(foreground,foreground));
        return button;
    }
}
