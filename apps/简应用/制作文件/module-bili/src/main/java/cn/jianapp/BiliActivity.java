package cn.jianapp;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class BiliActivity extends Activity {
    private static final int SAVE=91,FOLDER=92;
    private static final String QR_SCAN_HELP="截图后，在 B 站扫一扫中从相册选取。二维码约 3 分钟有效。";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService loginWorker=Executors.newSingleThreadScheduledExecutor();
    private BiliAccount account;
    private volatile BiliClient active,qrClient;
    private volatile int qrGeneration;
    private final Object loginLock=new Object();
    private boolean busy,awaitingSave;
    private BiliClient.Video video;
    private BiliClient.Part part;
    private BiliClient.Format format;
    private List<BiliClient.Format> formats=new ArrayList<>();
    private EditText link;
    private TextView loginState,qrState,refresh,parse,parts,quality,download,status,cancel,details;
    private LinearLayout videoSection;
    private ImageView qrImage,coverImage;
    private TextView folderButton,folderLabel;
    private Uri folderUri;
    private boolean loggedIn;
    private int coverGeneration;
    private Bitmap coverBitmap;
    private LinearProgressIndicator progress;
    private Bitmap qrBitmap;
    private long lastProgress;
    private Uri saveUri;
    private File job;

    @Override public void onCreate(Bundle state){
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);account=new BiliAccount(this);loggedIn=!account.load().isEmpty();String saved=getPreferences(0).getString("folder",null);if(saved!=null)folderUri=Uri.parse(saved);build();
        if(state!=null){link.setText(state.getString("link",""));if(state.getBoolean("working"))showStatus(status,"上次处理已中断。请重新解析，并检查保存位置有无未完成文件。",ToolUi.WARNING);}
        File[] old=getCacheDir().listFiles();String prefix="bili-job-"+android.os.Process.myPid()+"-";
        if(old!=null)for(File f:old)if(f.isDirectory()&&f.getName().startsWith("bili-job-")&&!f.getName().startsWith(prefix))HlsConverter.clean(f);
        int initialGeneration=qrGeneration;worker.execute(()->{
            String cookie=account.load();if(cookie.isEmpty())return;
            try{JSONObject n=new BiliClient(cookie).nav();String text=n.optBoolean("isLogin")?"已登录："+n.optString("uname","B站账号"):"登录已失效，请重新扫码";ui(()->{if(initialGeneration==qrGeneration){loggedIn=n.optBoolean("isLogin");showStatus(loginState,text,loggedIn?ToolUi.SUCCESS:ToolUi.WARNING);refresh.setText(loggedIn?"退出登录":"登录");}});}
            catch(Exception e){ui(()->{if(initialGeneration==qrGeneration)showStatus(loginState,"已保存登录状态，联网后可重新确认",ToolUi.WARNING);});}
        });
    }
    private void build(){
        LinearLayout page=ToolUi.page(this,"B 站下载");
        LinearLayout accountPanel=new LinearLayout(this);
        accountPanel.setOrientation(LinearLayout.VERTICAL);
        accountPanel.setPadding(ToolUi.dp(this,12),ToolUi.dp(this,8),ToolUi.dp(this,12),ToolUi.dp(this,8));
        accountPanel.setBackground(ToolUi.shape(this,JianV3.BILI_FILL,24,0));
        LinearLayout loginRow=new LinearLayout(this);loginRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cubeParams=new LinearLayout.LayoutParams(ToolUi.dp(this,48),ToolUi.dp(this,48));
        cubeParams.setMarginEnd(ToolUi.dp(this,8));
        loginRow.addView(JianV3.cube(this,JianV3.BILI_INK,false),cubeParams);
        loginState=ToolUi.text(this,"",14);loginRow.addView(loginState,new LinearLayout.LayoutParams(0,-2,1));
        showStatus(loginState,loggedIn?"正在确认账号…":"未登录",loggedIn?ToolUi.WARNING:ToolUi.MUTED);
        refresh=button(loggedIn?"退出登录":"登录",false,null,()->{if(loggedIn)logout();else startQr();});
        LinearLayout.LayoutParams loginAction=new LinearLayout.LayoutParams(-2,-2);
        loginAction.setMarginStart(ToolUi.dp(this,8));
        loginRow.addView(refresh,loginAction);
        accountPanel.addView(loginRow);
        qrImage=new ImageView(this);qrImage.setAdjustViewBounds(true);qrImage.setVisibility(View.GONE);qrImage.setContentDescription("B站登录二维码");
        int qrSide=ToolUi.dp(this,Math.min(220,Math.max(48,getResources().getConfiguration().screenWidthDp-48)));
        LinearLayout.LayoutParams qrLp=new LinearLayout.LayoutParams(qrSide,qrSide);qrLp.gravity=Gravity.CENTER_HORIZONTAL;qrLp.topMargin=ToolUi.dp(this,12);accountPanel.addView(qrImage,qrLp);
        qrState=ToolUi.subtitle(this,"");qrState.setVisibility(View.GONE);ToolUi.add(this,accountPanel,qrState,8);ToolUi.add(this,page,accountPanel,0);
        link=ToolUi.input(this,"视频链接 / BV / av");link.setMinLines(1);link.setMaxLines(3);link.setContentDescription("视频链接或BV号");link.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);link.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8192)});
        ToolUi.add(this,page,link,16);
        parse=button("解析视频",false,"search",this::parseVideo);ToolUi.add(this,page,parse,4);
        videoSection=new LinearLayout(this);
        videoSection.setOrientation(LinearLayout.VERTICAL);
        videoSection.setVisibility(View.GONE);
        LinearLayout videoCard=ToolUi.card(this);
        coverImage=new ImageView(this);coverImage.setScaleType(ImageView.ScaleType.CENTER_CROP);coverImage.setVisibility(View.GONE);coverImage.setContentDescription("视频封面，点击放大");coverImage.setClipToOutline(true);ToolUi.add(this,videoCard,coverImage,0);coverImage.getLayoutParams().height=ToolUi.dp(this,170);coverImage.setOnClickListener(v->showCover());
        coverImage.setFocusable(true);
        details=ToolUi.text(this,"",14);ToolUi.add(this,videoCard,details,8);
        parts=button("选择分 P",false,"list",this::choosePart);quality=button("选择清晰度",false,"video",this::chooseQuality);
        ToolUi.add(this,videoCard,parts,8);ToolUi.add(this,videoCard,quality,4);
        ToolUi.add(this,videoSection,videoCard,0);ToolUi.add(this,page,videoSection,12);
        folderLabel=ToolUi.subtitle(this,"");ToolUi.add(this,page,folderLabel,16);refreshFolder();
        folderButton=button("选择文件夹",false,"folder",this::chooseFolder);ToolUi.add(this,page,folderButton,4);
        download=button("下载并保存",true,"download",this::chooseSave);ToolUi.add(this,page,download,8);
        status=ToolUi.subtitle(this,"");status.setVisibility(View.GONE);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);ToolUi.add(this,page,status,12);
        progress=new LinearProgressIndicator(this);progress.setMax(100);progress.setIndicatorColor(JianV3.BILI_INK);progress.setTrackColor(JianV3.BILI_FILL);ToolUi.add(this,page,progress,8);
        cancel=button("取消处理",false,"close",this::cancel);ToolUi.add(this,page,cancel,8);
        setBusy(false);
    }
    private void ui(Runnable action){runOnUiThread(()->{if(!isDestroyed())action.run();});}
    private void startQr(){
        if(busy)return;stopQr();int generation=qrGeneration;BiliClient client=new BiliClient("");qrClient=client;
        showStatus(qrState,"正在生成登录二维码…",ToolUi.WARNING);qrImage.setVisibility(View.GONE);
        loginWorker.execute(()->{
            try{
                BiliClient.Qr q=client.qr();BitMatrix m=new MultiFormatWriter().encode(q.url,BarcodeFormat.QR_CODE,640,640,Collections.singletonMap(EncodeHintType.MARGIN,4));
                Bitmap bitmap=Bitmap.createBitmap(640,640,Bitmap.Config.ARGB_8888);int[] pixels=new int[640*640];for(int y=0;y<640;y++)for(int x=0;x<640;x++)pixels[y*640+x]=m.get(x,y)?0xff000000:0xffffffff;bitmap.setPixels(pixels,0,640,0,0,640,640);
                ui(()->{if(generation!=qrGeneration){bitmap.recycle();return;}if(qrBitmap!=null)qrBitmap.recycle();qrBitmap=bitmap;qrImage.setImageBitmap(bitmap);qrImage.setVisibility(View.VISIBLE);refresh.setText("登录");showStatus(qrState,QR_SCAN_HELP,ToolUi.WARNING);});
                pollQr(client,q,generation,SystemClock.elapsedRealtime()+180000);
            }catch(Exception e){ui(()->{if(generation==qrGeneration)showStatus(qrState,client.cancelled.get()?"已取消二维码登录":message(e),client.cancelled.get()?ToolUi.MUTED:ToolUi.ERROR);});}
        });
    }
    private void pollQr(BiliClient client,BiliClient.Qr q,int generation,long deadline){
        if(generation!=qrGeneration||isDestroyed())return;
        loginWorker.schedule(()->{
            if(generation!=qrGeneration||client.cancelled.get())return;
            try{
                if(SystemClock.elapsedRealtime()>deadline){client.cancel();ui(()->{if(generation==qrGeneration)showStatus(qrState,"二维码已过期，点「登录」刷新。",ToolUi.WARNING);});return;}
                BiliClient.Poll p=client.poll(q.key);
                if(p.code==0){
                    synchronized(loginLock){if(generation!=qrGeneration)return;account.save(p.cookie);}
                    ui(()->{if(generation==qrGeneration){loggedIn=true;refresh.setText("退出登录");showStatus(loginState,"已登录账号",ToolUi.SUCCESS);loadAccountName(generation);qrState.setVisibility(View.GONE);qrImage.setVisibility(View.GONE);format=null;formats.clear();updateSelection();}});return;
                }
                if(p.code==86038){client.cancel();ui(()->{if(generation==qrGeneration)showStatus(qrState,"二维码已过期，点「登录」刷新。",ToolUi.WARNING);});return;}
                if(p.code!=86101&&p.code!=86090)throw new IOException("扫码状态异常（"+p.code+"），请刷新二维码。");
                ui(()->{if(generation==qrGeneration)showStatus(qrState,p.code==86090?"已扫描，请在 B 站确认登录。":QR_SCAN_HELP,ToolUi.WARNING);});
                pollQr(client,q,generation,deadline);
            }catch(Exception e){if(generation==qrGeneration&&!client.cancelled.get()){ui(()->showStatus(qrState,"查询登录状态失败，正在重试…",ToolUi.WARNING));pollQr(client,q,generation,deadline);}}
        },2,TimeUnit.SECONDS);
    }
    private void stopQr(){synchronized(loginLock){qrGeneration++;BiliClient c=qrClient;qrClient=null;if(c!=null)c.cancel();}}
    private void logout(){if(busy)return;stopQr();account.clear();qrImage.setVisibility(View.GONE);loggedIn=false;refresh.setText("登录");showStatus(loginState,"未登录",ToolUi.MUTED);qrState.setVisibility(View.GONE);format=null;formats.clear();updateSelection();}
    private void parseVideo(){
        if(qrImage.getVisibility()==View.VISIBLE&&qrClient!=null&&!qrClient.cancelled.get()){ToolUi.error(this,"请先在 B 站完成扫码登录。点「登录」可刷新二维码。");return;}
        if(busy)return;String text=link.getText().toString();stopQr();qrImage.setVisibility(View.GONE);qrState.setVisibility(View.GONE);video=null;part=null;format=null;formats.clear();coverGeneration++;coverImage.setVisibility(View.GONE);videoSection.setVisibility(View.GONE);setBusy(true);showStatus(status,"正在解析视频…",ToolUi.WARNING);
        BiliClient client=new BiliClient(account.load());active=client;
        worker.execute(()->{
            try{BiliClient.Link parsed=client.resolve(text);BiliClient.Video result=client.video(parsed);BiliClient.Part selected=null;for(BiliClient.Part p:result.parts)if(p.number==parsed.page)selected=p;if(selected==null)throw new IOException("链接中的分 P 不存在，请检查链接。");List<BiliClient.Format> available=client.formats(result,selected,127);client.check();BiliClient.Part chosen=selected;
                ui(()->{video=result;loadCover(result);part=chosen;formats=available;format=available.get(0);setBusy(false);updateSelection();showStatus(status,null,ToolUi.MUTED);});
            }catch(Exception e){failed(e,client);}
        });
    }
    private void choosePart(){
        if(busy||video==null)return;String[] choices=new String[video.parts.size()];for(int i=0;i<choices.length;i++)choices[i]=video.parts.get(i).toString();
        new MaterialAlertDialogBuilder(this).setTitle("选择分 P").setItems(choices,(d,index)->{
            part=video.parts.get(index);format=null;formats.clear();setBusy(true);updateSelection();showStatus(status,"正在获取清晰度…",ToolUi.WARNING);BiliClient client=new BiliClient(account.load());active=client;BiliClient.Video v=video;BiliClient.Part p=part;
            worker.execute(()->{try{List<BiliClient.Format> list=client.formats(v,p,127);ui(()->{formats=list;format=list.get(0);setBusy(false);updateSelection();showStatus(status,null,ToolUi.MUTED);});}catch(Exception e){failed(e,client);}});
        }).setNegativeButton("取消",null).show();
    }
    private void chooseQuality(){if(busy||formats.isEmpty())return;String[] choices=new String[formats.size()];for(int i=0;i<choices.length;i++)choices[i]=formats.get(i).toString();new MaterialAlertDialogBuilder(this).setTitle("清晰度").setItems(choices,(d,i)->{format=formats.get(i);updateSelection();}).setNegativeButton("取消",null).show();}
    private void updateSelection(){
        videoSection.setVisibility(video==null?View.GONE:View.VISIBLE);
        if(video!=null){
            String partTitle=part==null||TextUtils.isEmpty(part.title)||TextUtils.equals(video.title,part.title)?"":"\n"+part.title;
            String estimate=format!=null&&format.estimate>0?String.format(Locale.CHINA,"\n约 %.1f MB",format.estimate/1048576.0):"";
            details.setText(video.title+partTitle+estimate);
        }
        parts.setText(part==null?"选择分 P":"分 P："+part.number);
        parts.setTextColor(ToolUi.stateColors(part==null?ToolUi.TEXT:ToolUi.BLUE,ToolUi.BLUE));
        quality.setText(format==null?"选择清晰度":format.toString());
        quality.setTextColor(ToolUi.stateColors(format==null?ToolUi.TEXT:ToolUi.BLUE,ToolUi.BLUE));
        controls();
    }
    private void controls(){for(TextView v:new TextView[]{refresh,parse,folderButton})v.setEnabled(!busy);link.setEnabled(!busy);parts.setEnabled(!busy&&video!=null);quality.setEnabled(!busy&&!formats.isEmpty());download.setEnabled(!busy&&format!=null);cancel.setVisibility(busy?View.VISIBLE:View.GONE);}
    private void setBusy(boolean value){busy=value;controls();progress.setIndeterminate(value);progress.setVisibility(value?View.VISIBLE:View.GONE);if(value){cancel.setEnabled(true);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
    private void chooseSave(){
        if(busy||format==null)return;
        String name=video.title+(video.parts.size()>1?"_P"+part.number:"");name=name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim();if(name.length()>90)name=name.substring(0,90);if(name.isEmpty())name="B站视频";
        if(folderUri!=null){createInFolder(name+".mp4");return;}awaitingSave=true;
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/mp4").putExtra(Intent.EXTRA_TITLE,name+".mp4");
        try{startActivityForResult(intent,SAVE);}catch(ActivityNotFoundException e){awaitingSave=false;ToolUi.error(this,"没有找到系统保存窗口。");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==FOLDER){if(result==RESULT_OK&&data!=null&&data.getData()!=null){Uri u=data.getData();try{getContentResolver().takePersistableUriPermission(u,data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION));folderUri=u;getPreferences(0).edit().putString("folder",u.toString()).apply();refreshFolder();}catch(Exception e){ToolUi.error(this,"无法保留文件夹权限，请重新选择。");}}return;}
        if(request!=SAVE)return;awaitingSave=false;if(result!=RESULT_OK||data==null||data.getData()==null)return;
        beginDownload(data.getData());
    }
    private void beginDownload(Uri output){
        if(format==null||video==null||part==null){deleteOutput(output);setBusy(false);ToolUi.error(this,"页面已重新打开，请重新解析后保存。");return;}
        saveUri=output;BiliClient.Video selectedVideo=video;BiliClient.Part selectedPart=part;int qualityId=format.quality;
        BiliClient client=new BiliClient(account.load());active=client;job=new File(getCacheDir(),"bili-job-"+android.os.Process.myPid()+"-"+UUID.randomUUID());File dir=job;
        setBusy(true);showStatus(status,"正在开始下载…",ToolUi.WARNING);lastProgress=0;
        worker.execute(()->{
            boolean success=false;try{
                if(!dir.mkdirs())throw new IOException("无法创建临时目录。");File mp4=BiliDownload.run(client,selectedVideo,selectedPart,qualityId,dir,this::progress);
                try(OutputStream out=getContentResolver().openOutputStream(output,"wt")){if(out==null)throw new IOException("无法写入保存位置。");BiliDownload.copy(mp4,out,client,this::progress);}client.check();success=true;
                ui(()->{setBusy(false);showStatus(status,"MP4 已保存",ToolUi.SUCCESS);new MaterialAlertDialogBuilder(this).setTitle("下载完成").setPositiveButton("播放",(d,w)->{try{startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(output,"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}catch(Exception e){ToolUi.error(this,"没有找到能播放 MP4 的应用，可从文件管理器打开。");}}).setNegativeButton("完成",null).show();});
            }catch(Exception e){failed(e,client);}finally{
                HlsConverter.clean(dir);if(!success)try{if(!android.provider.DocumentsContract.deleteDocument(getContentResolver(),output)){} }catch(Exception ignored){}
                if(job==dir)job=null;
            }
        });
    }
    private void loadAccountName(int generation){worker.execute(()->{try{JSONObject n=new BiliClient(account.load()).nav();ui(()->{if(generation==qrGeneration&&loggedIn)showStatus(loginState,"已登录："+n.optString("uname","B站账号"),ToolUi.SUCCESS);});}catch(Exception ignored){}});}
    private void chooseFolder(){if(busy)return;Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);if(folderUri!=null)i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,folderUri);try{startActivityForResult(i,FOLDER);}catch(Exception e){ToolUi.error(this,"没有找到文件夹选择窗口。");}}
    private void refreshFolder(){
        if(folderUri==null){showStatus(folderLabel,"每次选择保存位置",ToolUi.MUTED);return;}
        try{
            Uri doc=android.provider.DocumentsContract.buildDocumentUriUsingTree(folderUri,android.provider.DocumentsContract.getTreeDocumentId(folderUri));
            showStatus(folderLabel,"保存到："+FileNames.displayName(this,doc,"文档.md"),ToolUi.BLUE);
        }catch(Exception e){showStatus(folderLabel,"已选文件夹，可重新选择",ToolUi.MUTED);}
    }
    private void createInFolder(String name){
        Uri tree=folderUri;BiliClient preparation=new BiliClient("");active=preparation;setBusy(true);showStatus(status,"正在创建保存文件…",ToolUi.WARNING);
        worker.execute(()->{Uri out=null;try{
            preparation.check();Uri parent=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));Uri children=android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));Set<String> names=new HashSet<>();
            try(android.database.Cursor c=getContentResolver().query(children,new String[]{android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){if(c==null)throw new IOException("无法读取保存文件夹。");while(c.moveToNext()){preparation.check();names.add(c.getString(0));}}
            String candidate=name;int n=1;while(names.contains(candidate)){if(n>10000)throw new IOException("同名文件过多，请更换文件夹。");candidate=name.substring(0,name.length()-4)+" ("+(n++)+").mp4";}
            preparation.check();out=android.provider.DocumentsContract.createDocument(getContentResolver(),parent,"video/mp4",candidate);if(out==null)throw new IOException("无法创建文件，请重新选择保存文件夹。");preparation.check();Uri ready=out;
            runOnUiThread(()->{if(isDestroyed()||preparation.cancelled.get()){deleteOutput(ready);if(!isDestroyed())setBusy(false);return;}beginDownload(ready);});
        }catch(Exception e){if(out!=null)deleteOutput(out);if(preparation.cancelled.get())failed(e,preparation);else ui(()->{setBusy(false);showOperationError("无法创建保存文件。请检查文件夹权限和剩余空间后重新选择。");});}});
    }
    private void deleteOutput(Uri output){try{android.provider.DocumentsContract.deleteDocument(getContentResolver(),output);}catch(Exception ignored){}}
    private void loadCover(BiliClient.Video v){int generation=++coverGeneration;worker.execute(()->{try{Bitmap b=BiliCover.load(v.cover);runOnUiThread(()->{if(isDestroyed()||generation!=coverGeneration){b.recycle();return;}coverBitmap=b;coverImage.setImageBitmap(b);coverImage.setVisibility(View.VISIBLE);});}catch(Exception ignored){ui(()->{if(generation==coverGeneration)coverImage.setVisibility(View.GONE);});}});}
    private void showCover(){if(coverBitmap==null)return;ImageView image=new ImageView(this);image.setImageBitmap(coverBitmap);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);new MaterialAlertDialogBuilder(this).setTitle("视频封面").setView(image).setPositiveButton("关闭",null).show();}
    private void progress(String text,int percent){
        long now=SystemClock.elapsedRealtime();
        if(now-lastProgress<200&&percent<93)return;
        lastProgress=now;
        ui(()->{
            if(!busy||!cancel.isEnabled())return;
            showStatus(status,text,ToolUi.MUTED);
            progress.setIndeterminate(percent<0);
            if(percent>=0)progress.setProgressCompat(percent,false);
        });
    }
    private static String message(Exception e){String s=e.getMessage();return s==null||s.isBlank()?"处理失败，请检查网络后重试。":s;}
    private void failed(Exception e,BiliClient client){ui(()->{
        setBusy(false);
        if(client.cancelled.get()||e instanceof CancellationException){
            showStatus(status,"处理已取消。未完成输出会尝试删除，请检查保存位置。",ToolUi.MUTED);
        }else{
            showOperationError(message(e));
        }
    });}
    private void cancel(){BiliClient c=active;if(c!=null)c.cancel();cancel.setEnabled(false);showStatus(status,"正在取消…",ToolUi.WARNING);}
    @Override public void onBackPressed(){if(busy)new MaterialAlertDialogBuilder(this).setTitle("取消当前处理并返回？").setMessage("未完成的下载需要重新开始。").setPositiveButton("取消并返回",(d,w)->{cancel();finish();}).setNegativeButton("继续处理",null).show();else super.onBackPressed();}
    private void showOperationError(String message){
        showStatus(status,message,ToolUi.ERROR);
        status.post(()->{
            if(!isDestroyed()&&TextUtils.equals(status.getText(),message)){
                android.graphics.Rect bounds=new android.graphics.Rect();
                status.getDrawingRect(bounds);
                status.requestRectangleOnScreen(bounds);
            }
        });
    }
    private void showStatus(TextView view,String text,int color){
        if(!TextUtils.equals(view.getText(),text))view.setText(text);
        view.setTextColor(color);
        view.setVisibility(TextUtils.isEmpty(text)?View.GONE:View.VISIBLE);
    }
    private MaterialButton button(String title,boolean main,String icon,Runnable action){
        int style=main?com.google.android.material.R.attr.materialButtonStyle:androidx.appcompat.R.attr.borderlessButtonStyle;
        MaterialButton button=new MaterialButton(this,null,style);
        button.setText(title);
        if(icon!=null)button.setIconResource(AppIcons.resource(icon));
        button.setMinimumWidth(ToolUi.dp(this,48));
        button.setMinimumHeight(ToolUi.dp(this,48));
        if(main)button.setBackgroundTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{ToolUi.DISABLED_BG,JianV3.BILI_INK}));
        int foreground=main?ToolUi.SURFACE:JianV3.BILI_INK;
        button.setTextColor(ToolUi.stateColors(foreground,foreground));
        button.setIconTint(ToolUi.stateColors(foreground,foreground));
        button.setOnClickListener(v->action.run());
        return button;
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putString("link",link.getText().toString());b.putBoolean("working",busy||awaitingSave);}
    @Override protected void onDestroy(){stopQr();if(active!=null)active.cancel();worker.shutdown();loginWorker.shutdownNow();if(qrBitmap!=null){qrImage.setImageDrawable(null);qrBitmap.recycle();}super.onDestroy();}
}

