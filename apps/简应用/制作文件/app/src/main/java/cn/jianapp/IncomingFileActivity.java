package cn.jianapp;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A user-initiated handoff, not a general viewer or a private-path resolver. */
public class IncomingFileActivity extends Activity {
    public static final class Internal extends IncomingFileActivity { }
    public static final class DirectPlay extends IncomingFileActivity { }
    static final String SHOW_MOVE = "cn.jianapp.SHOW_MOVE";
    static final String PUBLIC_PATH = "cn.jianapp.PUBLIC_PATH";
    private static final int COPY_TO=71, BROWSE=72, MOVE_TO=73, MOVE_SOURCE_FOLDER=74, STORAGE_ACCESS=75, MOVE_SOURCE_FILE=76;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private Uri source;
    private String name="文件", mime="application/octet-stream";
    private boolean busy, choosing, sourceMoved, moveUnconfirmed;
    private boolean inspected;
    private Uri moveSourceTree;
    private String pendingTargetName="";
    private volatile IncomingTransfer.Control transferControl;
    private TextView info,status,save,move,locate,word,preview,markdown,video,cancel;
    private Context materialContext;
    private long length=-1,modified=-1;
    private TextView metadata,permission;
    private Uri moveSource;
    private boolean verifiedMove;
    private boolean resumeMoveAfterPermission, resumeMoveWhenReady, directPlayAttempted;

    @Override public void onCreate(Bundle state){
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        try{if(Intent.ACTION_SEND.equals(getIntent().getAction())&&incoming(getIntent())==null&&getIntent().getCharSequenceExtra(Intent.EXTRA_TEXT)!=null){
            startActivity(new Intent(getIntent()).setClass(this,DownloadShareActivity.class));finish();return;
        }}catch(RuntimeException invalid){/* Invalid external data is reported by the normal file path below. */}
        buildUi();
        try {
            source=incoming(getIntent());
            String suppliedType=getIntent().getType();
            if(suppliedType!=null&&suppliedType.contains("/"))mime=suppliedType;
            if (source == null && this instanceof Internal && Intent.ACTION_VIEW.equals(getIntent().getAction())) {
                String path = getIntent().getStringExtra(PUBLIC_PATH);
                if (path != null && IncomingSourceAccess.allFiles()) source = Uri.fromFile(new File(path));
            }
            if(!allowed(source)){status.setText("未收到可访问的本地文件。请在原应用中选择一个文件，再使用“其他应用打开”或“分享”。");return;}
            if(state!=null){
                sourceMoved=state.getBoolean("sourceMoved");
                moveUnconfirmed=state.getBoolean("moveUnconfirmed");
                if(sourceMoved){status.setText("原文件已移动，请从目标位置重新打开。");return;}
                if(moveUnconfirmed){status.setText("上次系统移动结果无法确认。请在系统文件管理器检查原文件夹和目标文件夹，不要重复移动。");return;}
                choosing=state.getBoolean("choosing");
                String parentTree=state.getString("moveSourceTree");if(parentTree!=null)moveSourceTree=Uri.parse(parentTree);
                pendingTargetName=state.getString("targetName","");
                verifiedMove=state.getBoolean("verifiedMove");String selected=state.getString("moveSource");if(selected!=null)moveSource=Uri.parse(selected);
                resumeMoveAfterPermission=state.getBoolean("resumeMoveAfterPermission");
                directPlayAttempted=state.getBoolean("directPlayAttempted");
                if(state.getBoolean("busy"))status.setText("上次传输已中断。请检查源文件及目标文件夹；复制可能留下未完成文件，移动结果可能尚未确认。未自动重试。\n目标文件："+pendingTargetName);
                if(state.getBoolean("busy")&&moveSource!=null){moveUnconfirmed=true;status.setText("上次移动已中断，结果未确认。请检查原目录和目标目录，勿重复操作。");return;}
            }
            worker.execute(this::inspect);
        } catch(Exception e){status.setText("无法读取传入的文件，请从原应用重新打开。");}
    }
    static Uri incoming(Intent intent){
        if(intent==null)return null;
        if(Intent.ACTION_VIEW.equals(intent.getAction()))return intent.getData();
        if(Intent.ACTION_SEND.equals(intent.getAction())){
            Object stream=intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if(stream instanceof Uri)return (Uri)stream;
            ClipData clip=intent.getClipData();
            if(clip!=null&&clip.getItemCount()==1)return clip.getItemAt(0).getUri();
        }
        return null;
    }
    private boolean allowed(Uri uri){
        if(uri==null)return false;
        // Never turn our own private providers or arbitrary local files into an export proxy.
        if("content".equals(uri.getScheme())){
            android.content.pm.ProviderInfo p=getPackageManager().resolveContentProvider(uri.getAuthority(),0);
            return p!=null&&!getPackageName().equals(p.packageName);
        }
        if("file".equals(uri.getScheme()))try{
            String path=new File(uri.getPath()).getCanonicalPath();
            String root=Environment.getExternalStorageDirectory().getCanonicalPath()+"/";
            return path.startsWith(root)&&PhoneDirectories.publicFile(new File(path));
        }catch(Exception ignored){}
        return false;
    }
    private void inspect(){
        try{
            if("content".equals(source.getScheme())){
                try{
                    String type=getContentResolver().getType(source);
                    if(type!=null&&type.contains("/")&&!"application/octet-stream".equals(type))mime=type;
                }catch(RuntimeException unavailable){/* Keep the MIME supplied by the opening app. */}
                try(Cursor c=getContentResolver().query(source,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                    if(c!=null&&c.moveToFirst()){
                        int n=c.getColumnIndex(OpenableColumns.DISPLAY_NAME),s=c.getColumnIndex(OpenableColumns.SIZE);
                        if(n>=0&&!c.isNull(n))name=c.getString(n);
                        if(s>=0&&!c.isNull(s))length=c.getLong(s);
                    }
                }catch(RuntimeException unavailable){/* Metadata is optional when the file itself is readable. */}
                            try(Cursor time=getContentResolver().query(source,new String[]{DocumentsContract.Document.COLUMN_LAST_MODIFIED},null,null,null)){
                    if(time!=null&&time.moveToFirst()&&!time.isNull(0))modified=time.getLong(0);
                }catch(Exception unavailable){}
                if(modified<=0)try(Cursor time=getContentResolver().query(source,new String[]{MediaStore.MediaColumns.DATE_MODIFIED},null,null,null)){
                    if(time!=null&&time.moveToFirst()&&!time.isNull(0))modified=time.getLong(0)*1000L;
                }catch(Exception unavailable){}
            }else {File f=new File(source.getPath());name=f.getName();length=f.length();modified=f.lastModified();}
            if(modified<=0)try{android.system.StructStat stat=IncomingSourceAccess.stat(this,source);
                if(android.system.OsConstants.S_ISREG(stat.st_mode))modified=stat.st_mtime*1000L;
            }catch(Exception unavailable){}
            name=safeName(name);
            // Check the grant before offering a save. Read no contents on the main thread.
            try(InputStream stream=getContentResolver().openInputStream(source)){if(stream==null)throw new IOException();}
            runOnUiThread(()->{
                if(isDestroyed())return;
                String extension=name.toLowerCase(Locale.ROOT);
                preview.setVisibility("content".equals(source.getScheme())?View.VISIBLE:View.GONE);
                markdown.setVisibility(mime.startsWith("text/")||extension.matches(".*\\.(md|markdown|txt|json|xml|csv|log|yaml|yml)")?View.VISIBLE:View.GONE);
                info.setText(name);
                metadata.setText("大小："+(length<0?"未知":android.text.format.Formatter.formatFileSize(this,length))
                        +"\n修改时间："+(modified<=0?"未知":java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT).format(new java.util.Date(modified))));
                inspected=true;refreshTransferButtons();
                word.setVisibility(extension.matches(".*\\.docx?")?View.VISIBLE:View.GONE);
                video.setVisibility(mime.startsWith("video/")||mime.startsWith("audio/")||extension.matches(".*\\.(mp4|mkv|mov|webm|ts|m4v|3gp|avi|mp3|flac|wav|m4a|ogg)")?View.VISIBLE:View.GONE);
                if(status.getText().length()==0)status.setVisibility(View.GONE);
                if (this instanceof DirectPlay && !directPlayAttempted) {
                    directPlayAttempted=true;
                    playFile();
                }
                if(resumeMoveWhenReady){resumeMoveWhenReady=false;prepareMove();}
                if (this instanceof Internal && getIntent().getBooleanExtra(SHOW_MOVE, false)) {
                    getIntent().removeExtra(SHOW_MOVE);
                    chooseTransfer(true);
                }
            });
        }catch(Exception e){runOnUiThread(()->{if(!isDestroyed())status.setText("无法读取文件，原应用可能没有授予访问权限。请返回原应用重新分享，或先下载到手机公共文件夹。");});}
    }
    static String safeName(String value){
        if(value==null||value.trim().isEmpty())return "文件";
        String n=value.replaceAll("[\\\\/\\p{Cntrl}]","_");
        return n.length()>200?n.substring(n.length()-200):n;
    }
    private void browse(Uri uri){
        // The platform external-storage provider defines volume:path document IDs.
        // Only this known provider can safely be mapped to a parent document.
        if(uri!=null&&"com.android.externalstorage.documents".equals(uri.getAuthority()))try{
            String id=DocumentsContract.getDocumentId(uri);int slash=id.lastIndexOf('/'),colon=id.indexOf(':');
            if(colon>=0){
                String parent=slash>colon?id.substring(0,slash):id.substring(0,colon+1);
                Uri folder=DocumentsContract.buildDocumentUri(uri.getAuthority(),parent);
                for(String pkg:new String[]{"com.android.documentsui","com.google.android.documentsui"})try{
                    startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(folder,DocumentsContract.Document.MIME_TYPE_DIR).setPackage(pkg));return;
                }catch(ActivityNotFoundException|SecurityException ignored){}
            }
        }catch(IllegalArgumentException ignored){}
        // Official document navigator hint; opaque QQ/WeChat URIs are never guessed into paths.
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY,true).putExtra(DocumentsContract.EXTRA_INITIAL_URI,uri);
        try{startActivityForResult(intent,BROWSE);Toast.makeText(this,"已请求系统定位；这是浏览窗口，返回即可。系统可能不支持定位。",Toast.LENGTH_LONG).show();}
        catch(ActivityNotFoundException|SecurityException e){message("系统无法打开此位置，请使用文件管理器或另存文件。");}
    }
    private void chooseTransfer(boolean moving){
        if(busy||choosing||sourceMoved||moveUnconfirmed||source==null||!inspected)return;
        status.setVisibility(View.VISIBLE);
        if(!moving){moveSource=null;moveSourceTree=null;pickFolder(false);return;}
        prepareMove();
    }
    private void prepareMove(){
        choosing=true;refreshTransferButtons();worker.execute(()->{
            File local=IncomingSourceAccess.allFiles()?IncomingSourceAccess.publicFile(this,source):null;
            boolean deletable=IncomingSourceAccess.deletable(this,source);
            runOnUiThread(()->{if(isDestroyed())return;choosing=false;
                if (local != null) {
                    moveSource = Uri.fromFile(local);
                    moveSourceTree = null;
                    verifiedMove = true;
                    new MaterialAlertDialogBuilder(materialContext).setTitle("选择目标位置")
                            .setItems(new String[]{"手机存储", "系统文件夹"}, (dialog, index) -> {
                                if (index == 0) PhoneFileMove.chooseFolder(this, materialContext, worker,
                                        Environment.getExternalStorageDirectory(), target -> confirmPhoneMove(local, target));
                                else pickFolder(true);
                            }).setNegativeButton("取消", null).show();
                } else if (deletable) {
                    moveSource = source;
                    moveSourceTree = null;
                    verifiedMove = true;
                    pickFolder(true);
                } else if (Build.VERSION.SDK_INT >= 30 && !IncomingSourceAccess.allFiles()) {
                    storageAccess(true);
                } else {
                    authorizeSource();
                }
                refreshTransferButtons();
            });
        });
    }

    private void confirmPhoneMove(File original, File target) {
        if (busy || sourceMoved || moveUnconfirmed) return;
        new MaterialAlertDialogBuilder(materialContext).setTitle("确认移动")
                .setMessage(name + "\n\n来源　" + FileManagerStore.label(original.getParent())
                        + "\n目标　" + FileManagerStore.label(target.getPath()))
                .setNegativeButton("取消", null)
                .setPositiveButton("移动", (dialog, which) -> moveInPhoneStorage(original, target)).show();
    }

    private void moveInPhoneStorage(File original, File target) {
        if (busy || sourceMoved || moveUnconfirmed) return;
        busy = true;
        IncomingTransfer.Control control = new IncomingTransfer.Control();
        transferControl = control;
        refreshTransferButtons();
        cancel.setEnabled(true);
        cancel.setVisibility(View.VISIBLE);
        status.setText("正在校验来源与目标目录…");
        worker.execute(() -> {
            IncomingTransfer.Result result = null;
            String reason = null;
            try {
                PhoneFileMove transfer = new PhoneFileMove(original, target);
                long[] last = {0};
                result = IncomingTransfer.move(transfer, control, (phase, bytes) -> {
                    long now = SystemClock.elapsedRealtime();
                    if (now - last[0] < 300) return;
                    last[0] = now;
                    runOnUiThread(() -> {
                        if (!isDestroyed() && !control.isCancelled()) status.setText((phase.equals("copy") ? "正在复制" : "正在校验")
                                + " · " + android.text.format.Formatter.formatFileSize(this, bytes));
                    });
                });
            } catch (Exception failure) {
                reason = failure instanceof IOException ? failure.getMessage() : "来源文件无法读取，或目标文件夹不可写。";
            }
            IncomingTransfer.Result outcome = result;
            String error = reason;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                cancel.setVisibility(View.GONE);
                sourceMoved = outcome != null && outcome.outcome == IncomingTransfer.Outcome.MOVED;
                moveUnconfirmed = outcome != null && outcome.outcome == IncomingTransfer.Outcome.MOVE_UNCONFIRMED;
                String text;
                if (sourceMoved) text = "移动完成\n" + FileManagerStore.label(new File(target, original.getName()).getPath());
                else if (moveUnconfirmed) text = "目标已校验，原文件删除结果未确认。请检查两处目录。";
                else if (error != null) text = error;
                else text = "原文件保留。请检查目标目录中是否留下了文件。";
                status.setText(text);
                ToolUi.statusTone(this, status, sourceMoved ? ToolUi.SUCCESS : ToolUi.WARNING,
                        sourceMoved ? ToolUi.SUCCESS_CONTAINER : ToolUi.WARNING_CONTAINER);
                refreshTransferButtons();
                new MaterialAlertDialogBuilder(materialContext).setTitle(sourceMoved ? "移动完成" : "移动未完成")
                        .setMessage(text).setPositiveButton("知道了", null).show();
            });
        });
    }
    private void storageAccess(){
        storageAccess(false);
    }
    private void storageAccess(boolean moving){
        if(busy||choosing)return;
        if(Build.VERSION.SDK_INT<30){message("此系统请使用原文件夹授权。");return;}
        new MaterialAlertDialogBuilder(materialContext).setTitle("公共文件访问")
                .setMessage(moving?"开启文件访问后，继续选择移动目标。":"允许移动和定位手机公共存储文件。")
                .setNegativeButton(moving?"选择原文件":"取消",(d,w)->{if(moving)pickSourceFile();})
                .setPositiveButton(IncomingSourceAccess.allFiles()?"管理权限":"去授权",(d,w)->{
                    resumeMoveAfterPermission=moving;
                    try{startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())),STORAGE_ACCESS);}
                    catch(RuntimeException unavailable){resumeMoveAfterPermission=false;if(moving)authorizeSource();else message("系统未提供此权限入口，可改用文件夹授权。");}
                }).show();
    }
    private void authorizeSource(){
        status.setVisibility(View.VISIBLE);
        status.setText("请授权原文件");
        new MaterialAlertDialogBuilder(materialContext).setTitle("授权原文件")
                .setItems(new String[]{"选择原文件","选择原文件夹"},(dialog,index)->{
                    if(index==0)pickSourceFile();else pickTree(MOVE_SOURCE_FOLDER);
                }).setNegativeButton("取消",null).show();
    }
    private void pickSourceFile(){
        if(busy||choosing||sourceMoved)return;
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI,source);
        choosing=true;refreshTransferButtons();
        try{startActivityForResult(intent,MOVE_SOURCE_FILE);}
        catch(ActivityNotFoundException|SecurityException unavailable){choosing=false;refreshTransferButtons();message("系统无法选择原文件。");}
    }
    private void locateSource(){
        if(busy||!inspected)return;
        if(DocumentsContract.isDocumentUri(this,source)){browse(source);return;}
        worker.execute(()->{File local=IncomingSourceAccess.publicFile(this,source);runOnUiThread(()->{
            if(isDestroyed())return;
            if(local!=null)new MaterialAlertDialogBuilder(materialContext).setTitle("原文件位置").setMessage(local.getParent())
                    .setNegativeButton("关闭",null).setPositiveButton("查看目录",(d,w)->browse(IncomingSourceAccess.folderHint(local))).show();
            else message("来源没有公开可定位目录。公共文件可尝试授予文件访问权限；应用私有文件只能由来源应用定位。");
        });});
    }    private void pickFolder(boolean moving){
        pickTree(moving?MOVE_TO:COPY_TO);
    }
    private void pickTree(int request){
        if(busy||choosing||sourceMoved)return;
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        choosing=true;refreshTransferButtons();
        try{startActivityForResult(intent,request);}
        catch(ActivityNotFoundException|SecurityException unavailable){choosing=false;refreshTransferButtons();message("系统未提供可写入的目标文件夹选择窗口。");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==STORAGE_ACCESS){
            permission.setText(IncomingSourceAccess.allFiles()?"管理公共文件访问权限":"授权公共文件访问");
            boolean resume=resumeMoveAfterPermission;resumeMoveAfterPermission=false;
            refreshTransferButtons();
            if(resume){
                if(!IncomingSourceAccess.allFiles())authorizeSource();
                else if(inspected)prepareMove();
                else resumeMoveWhenReady=true;
            }
            return;
        }
        if(request!=COPY_TO&&request!=MOVE_TO&&request!=MOVE_SOURCE_FOLDER&&request!=MOVE_SOURCE_FILE)return;
        choosing=false;refreshTransferButtons();
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri tree=data.getData();
        if(request==MOVE_SOURCE_FILE){
            if(busy||sourceMoved||moveUnconfirmed)return;
            choosing=true;refreshTransferButtons();status.setText("正在核对原文件…");
            worker.execute(()->{
                boolean valid=false;
                try{valid=IncomingSourceAccess.same(IncomingSourceAccess.stat(this,source),IncomingSourceAccess.stat(this,tree))
                        &&IncomingSourceAccess.deletable(this,tree);}catch(Exception unavailable){}
                boolean accepted=valid;
                runOnUiThread(()->{if(isDestroyed())return;choosing=false;refreshTransferButtons();
                    if(accepted){moveSource=tree;moveSourceTree=null;verifiedMove=true;pickFolder(true);}
                    else moveUnavailable("所选文件与原文件不一致，或未获得删除权限。");
                });
            });return;
        }
        if(busy||sourceMoved||source==null||!DocumentsContract.isTreeUri(tree)){message("目标文件夹无效，请重新选择。");return;}
        if(request==MOVE_SOURCE_FOLDER){
            choosing=true;refreshTransferButtons();status.setText("正在核对原文件是否是所选文件夹的直接子项…");
            worker.execute(()->{
                boolean valid=false;try{moveSource=IncomingDocumentMove.sourceInParent(this,source,tree);valid=IncomingDocumentMove.supportsMove(this,moveSource)||IncomingSourceAccess.deletable(this,moveSource);}catch(Exception rejected){}
                boolean accepted=valid;runOnUiThread(()->{if(isDestroyed())return;choosing=false;refreshTransferButtons();
                    if(accepted){moveSourceTree=tree;status.setText("原文件夹已确认，请选择目标文件夹。");pickFolder(true);}
                    else moveUnavailable("无法确认所选文件夹是原文件的直接父文件夹，或缺少读写授权。没有执行移动；可以重新选择，或明确改用复制。");
                });
            });return;
        }
        if(request==MOVE_TO){
                        if(moveSource==null){moveUnavailable("来源授权已失效，请重新选择原目录。");return;}
            verifiedMove=moveSourceTree==null||!moveSourceTree.getAuthority().equals(tree.getAuthority())||!IncomingDocumentMove.supportsMove(this,moveSource);
            busy=true;pendingTargetName=name;transferControl=new IncomingTransfer.Control();refreshTransferButtons();cancel.setEnabled(true);cancel.setVisibility(View.VISIBLE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);status.setText("正在核对移动授权和目录…");
            worker.execute(()->{if(verifiedMove)verifiedMove(tree);else nativeMove(tree);});return;
        }
        busy=true;pendingTargetName=IncomingDocumentTransfer.uniqueName(name);transferControl=new IncomingTransfer.Control();refreshTransferButtons();cancel.setEnabled(true);cancel.setVisibility(View.VISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);status.setText("正在准备目标文件，请保持页面打开…");
        worker.execute(()->transfer(tree));
    }
    private void transfer(Uri tree){
        IncomingDocumentTransfer files=null;IncomingTransfer.Result result=null;
        IncomingTransfer.Control control=transferControl;long[] last={0};
        try{
            if(control.isCancelled())throw new CancellationException();
            files=new IncomingDocumentTransfer(this,source,tree,mime,pendingTargetName);
            IncomingDocumentTransfer ready=files;
            runOnUiThread(()->{pendingTargetName=ready.destinationName;if(!isDestroyed())status.setText("目标新文件："+ready.destinationName+"\n正在复制…");});
            result=IncomingTransfer.run(files,control,(phase,count)->{
                long now=SystemClock.elapsedRealtime();if(now-last[0]<250&&!phase.equals("delete"))return;last[0]=now;
                String action=phase.equals("verify")?"正在校验目标":"正在复制";
                runOnUiThread(()->{if(!isDestroyed())status.setText(action+String.format(Locale.CHINA," · %.1f MB",count/1048576.0));});
            });
        }catch(Exception failed){/* Keep both sides; never delete a target or guess source identity. */}
        IncomingDocumentTransfer completedFiles=files;IncomingTransfer.Result completed=result;
        runOnUiThread(()->{
            if(isDestroyed())return;busy=false;cancel.setVisibility(View.GONE);getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            String text;
            if(completed!=null&&completed.outcome==IncomingTransfer.Outcome.COPIED)text="复制完成，原文件保持不变。";
            else if(completed!=null&&completed.outcome==IncomingTransfer.Outcome.SAME_FILE)text="目标与原文件是同一文档，已停止，未写入或删除。";
            else text=(control.isCancelled()?"已取消，原文件未删除。":"传输或校验失败，原文件未删除。")+"目标可能有未完成文件。";
            text+="\n目标文件："+(completedFiles==null?pendingTargetName+"（创建结果未确认，请检查所选文件夹）":completedFiles.destinationName);
            status.setText(text);
            if(completed!=null&&completed.outcome==IncomingTransfer.Outcome.COPIED)
                ToolUi.statusTone(this,status,ToolUi.SUCCESS,ToolUi.SUCCESS_CONTAINER);
            else if(control.isCancelled()) ToolUi.statusTone(this,status,ToolUi.WARNING,ToolUi.WARNING_CONTAINER);
            else ToolUi.statusTone(this,status,ToolUi.ERROR,ToolUi.ERROR_CONTAINER);
            refreshTransferButtons();
            MaterialAlertDialogBuilder dialog=new MaterialAlertDialogBuilder(materialContext).setTitle(sourceMoved?"移动完成":"传输结果").setMessage(text).setPositiveButton("知道了",null);
            if(completedFiles!=null)dialog.setNeutralButton("查看目标位置",(d,w)->browse(completedFiles.destination));
            dialog.show();
        });
    }
    private void moveUnavailable(String reason){
        status.setVisibility(View.VISIBLE);
        status.setText(reason);
        ToolUi.statusTone(this,status,ToolUi.WARNING,ToolUi.WARNING_CONTAINER);
        new MaterialAlertDialogBuilder(materialContext).setTitle("移动不可用").setMessage(reason)
                .setNegativeButton("取消",null).setNeutralButton("复制到",(d,w)->chooseTransfer(false))
                .setPositiveButton("重新授权",(d,w)->authorizeSource()).show();
    }
    private void verifiedMove(Uri target){
        IncomingVerifiedMove operation=null;IncomingTransfer.Result result=null;
        try{
            pendingTargetName=IncomingDocumentTransfer.uniqueName(name);
            operation=new IncomingVerifiedMove(this,moveSource,moveSourceTree,target,mime,pendingTargetName);
            long[] last={0};result=IncomingTransfer.move(operation,transferControl,(phase,bytes)->{
                long now=SystemClock.elapsedRealtime();if(now-last[0]<300)return;last[0]=now;
                runOnUiThread(()->{if(!isDestroyed())status.setText((phase.equals("copy")?"正在复制":"正在校验")+" · "+android.text.format.Formatter.formatFileSize(this,bytes));});
            });
        }catch(Exception failure){/* No deletion before verified copy. */}
        IncomingVerifiedMove completed=operation;IncomingTransfer.Result outcome=result;
        runOnUiThread(()->{
            if(isDestroyed())return;busy=false;cancel.setVisibility(View.GONE);getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            String text;
            if(outcome!=null&&outcome.outcome==IncomingTransfer.Outcome.MOVED){sourceMoved=true;text="移动完成";}
            else if(outcome!=null&&outcome.outcome==IncomingTransfer.Outcome.MOVE_UNCONFIRMED){moveUnconfirmed=true;text="目标已校验，来源删除结果未确认。请检查两边，勿重复移动。";}
            else if(outcome!=null&&outcome.verifiedCopy)text="已复制并校验，原文件保留。来源已改变、取消或没有可用的删除授权。";
            else text="移动未完成，原文件保留。目标可能有未完成文件。";
            status.setText(text);ToolUi.statusTone(this,status,sourceMoved?ToolUi.SUCCESS:ToolUi.WARNING,sourceMoved?ToolUi.SUCCESS_CONTAINER:ToolUi.WARNING_CONTAINER);refreshTransferButtons();
            MaterialAlertDialogBuilder resultDialog=new MaterialAlertDialogBuilder(materialContext).setTitle("移动结果").setMessage(text).setPositiveButton("知道了",null);
            if(completed!=null)resultDialog.setNeutralButton("查看目标位置",(d,w)->browse(completed.destination()));resultDialog.show();
        });
    }
    private void nativeMove(Uri targetTree){
        IncomingDocumentMove operation=new IncomingDocumentMove(this,moveSource,moveSourceTree,targetTree);
        IncomingNativeMove.Outcome outcome=IncomingNativeMove.run(new IncomingNativeMove.Operation(){
            public void validate()throws Exception{operation.validate();}
            public void moveOnce()throws Exception{
                runOnUiThread(()->{if(!isDestroyed()){cancel.setEnabled(false);status.setText("系统正在移动文件，请等待提供方返回结果…");}});
                operation.moveOnce();
            }
            public boolean verifyResult()throws Exception{return operation.verifyResult();}
        },transferControl);
        runOnUiThread(()->{
            if(isDestroyed())return;busy=false;cancel.setVisibility(View.GONE);getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            String text;
            if(outcome==IncomingNativeMove.Outcome.MOVED){sourceMoved=true;text="移动完成，已确认文件位于目标文件夹，原文件夹中不再包含此文件。\n目标文件："+operation.destinationName;}
            else if(outcome==IncomingNativeMove.Outcome.UNCONFIRMED){moveUnconfirmed=true;text="系统移动已提交，但结果无法确认。请检查原文件夹与目标文件夹，不要重复移动。\n文件："+name;}
            else if(outcome==IncomingNativeMove.Outcome.CANCELLED)text="已取消，尚未向系统提交移动，原文件保持不变。";
            else {refreshTransferButtons();moveUnavailable("无法安全确认移动权限、直接父目录或目标目录。没有执行移动；可明确改用复制。");return;}
            status.setText(text);
            if(outcome==IncomingNativeMove.Outcome.MOVED) ToolUi.statusTone(this,status,ToolUi.SUCCESS,ToolUi.SUCCESS_CONTAINER);
            else ToolUi.statusTone(this,status,ToolUi.WARNING,ToolUi.WARNING_CONTAINER);
            refreshTransferButtons();
            if(outcome==IncomingNativeMove.Outcome.UNCONFIRMED){move.setEnabled(false);}
            MaterialAlertDialogBuilder result=new MaterialAlertDialogBuilder(materialContext).setTitle(outcome==IncomingNativeMove.Outcome.MOVED?"移动完成":"移动结果").setMessage(text).setPositiveButton("知道了",null);
            if(outcome==IncomingNativeMove.Outcome.MOVED)result.setNeutralButton("查看目标位置",(d,w)->browse(operation.destination));
            result.show();
        });
    }
    private void refreshTransferButtons(){
        boolean enabled=inspected&&!busy&&!choosing&&!sourceMoved&&!moveUnconfirmed;
        save.setEnabled(enabled);move.setEnabled(enabled);
        for(TextView action:new TextView[]{word,preview,markdown,video})action.setEnabled(enabled);
        locate.setEnabled(enabled);permission.setEnabled(!busy&&!choosing);
    }
    private void cancelTransfer(){IncomingTransfer.Control control=transferControl;if(control==null)return;boolean accepted=control.cancel();cancel.setEnabled(false);status.setText(accepted?"正在取消，等待当前操作结束；尚未提交的移动不会执行。":"系统移动已经提交，正在等待结果；不能保证取消，请勿重复操作。");}
    private void convertWord(){
        ModuleRegistry.open(this,"pdf",source,mime);
    }
    private void playFile(){
        if(busy||!inspected||sourceMoved)return;
        ModuleRegistry.open(this,"player",source,mime);
        if(this instanceof DirectPlay && ModuleRegistry.find(this,"player")!=null&&!ModuleRuntime.needsRestart("player"))finish();
    }
    @Override public void onBackPressed(){if(!busy){super.onBackPressed();return;}new MaterialAlertDialogBuilder(materialContext).setTitle("正在传输文件").setMessage("复制取消后原文件保留，目标可能有未完成文件；系统移动一旦提交则不能保证取消。请等待当前操作结束后再返回。").setNegativeButton("继续等待",null).setPositiveButton("请求取消",(d,w)->cancelTransfer()).show();}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putBoolean("busy",busy);state.putBoolean("choosing",choosing);state.putBoolean("sourceMoved",sourceMoved);state.putBoolean("moveUnconfirmed",moveUnconfirmed);state.putString("moveSourceTree",moveSourceTree==null?null:moveSourceTree.toString());state.putString("targetName",pendingTargetName);state.putBoolean("verifiedMove",verifiedMove);state.putString("moveSource",moveSource==null?null:moveSource.toString());state.putBoolean("resumeMoveAfterPermission",resumeMoveAfterPermission);state.putBoolean("directPlayAttempted",directPlayAttempted);}
    @Override protected void onDestroy(){cancelled.set(true);IncomingTransfer.Control control=transferControl;if(control!=null)control.cancel();worker.shutdown();super.onDestroy();}
    private void buildUi(){
        materialContext=new ContextThemeWrapper(this,cn.jianapp.common.R.style.Theme_JianHostMaterial);
        LinearLayout page=ToolUi.page(this,"文件操作");
        info=ToolUi.text(this,"正在读取文件…",18);info.setTextIsSelectable(true);info.setTypeface(null,android.graphics.Typeface.BOLD);
        ToolUi.add(this,page,info,0);metadata=ToolUi.subtitle(this,"");ToolUi.add(this,page,metadata,6);
        status=ToolUi.status(this,"");status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);ToolUi.add(this,page,status,8);
        ToolUi.section(this,page,"打开与处理",null);LinearLayout open=ToolUi.groupCard(this);ToolUi.add(this,page,open,4);
        preview=button("预览文件",()->{if(!busy&&inspected)try{ViewerEntry.open(this,source,mime);}catch(RuntimeException error){message("无法预览，请从来源应用重新分享。");}});preview.setVisibility(View.GONE);addAction(open,preview,0);
        markdown=button("编辑文本",()->{if(!busy)ModuleRegistry.open(this,"documents",source,mime);});markdown.setVisibility(View.GONE);addAction(open,markdown,0);
        video=button("直接播放",this::playFile);video.setVisibility(View.GONE);addAction(open,video,0);
        word=button("Word 转 PDF",this::convertWord);word.setVisibility(View.GONE);addAction(open,word,0);
        ToolUi.section(this,page,"文件操作",null);LinearLayout files=ToolUi.groupCard(this);ToolUi.add(this,page,files,4);
        save=button("复制到",()->chooseTransfer(false));save.setEnabled(false);addAction(files,save,0);
        move=button("移动到",()->chooseTransfer(true));move.setEnabled(false);addAction(files,move,0);
        locate=button("查看原文件位置",this::locateSource);locate.setEnabled(false);addAction(files,locate,0);
        cancel=button("取消传输",this::cancelTransfer);cancel.setVisibility(View.GONE);addAction(files,cancel,0);
        permission=button(IncomingSourceAccess.allFiles()?"管理公共文件访问权限":"授权公共文件访问",this::storageAccess);addAction(page,permission,12);
    }    private void addAction(LinearLayout page,View action,int gap){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(gap);params.gravity=Gravity.START;
        page.addView(action,params);
    }
    private TextView button(String text,Runnable action){return button(text,androidx.appcompat.R.attr.borderlessButtonStyle,action);}
    private TextView button(String text,int styleAttr,Runnable action){
        MaterialButton button=new MaterialButton(materialContext,null,styleAttr);
        button.setText(text);button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);button.setMinimumHeight(dp(48));button.setMinHeight(dp(48));button.setMinWidth(dp(48));button.setStateListAnimator(null);
        button.setOnClickListener(v->action.run());return button;
    }
    private void message(String s){new MaterialAlertDialogBuilder(materialContext).setMessage(s).setPositiveButton("知道了",null).show();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
}

