package cn.jianapp;

import android.app.*;
import android.content.*;
import android.graphics.Rect;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import android.util.Xml;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.xmlpull.v1.XmlSerializer;

/** Real DocumentsProvider adapter checks; no production deletion, no user files or registry mocks. */
public final class IncomingTransferDeviceRunner extends Instrumentation {
    private static final int DEFAULT_MANUAL_TIMEOUT_SECONDS=180;
    private static final int MAX_MANUAL_TIMEOUT_SECONDS=600;
    private final StringBuilder log=new StringBuilder();private Context host;private String run;private boolean setup;
    private String uiMode;
    private String manualTimeoutArgument;
    private Activity incomingPage;
    private boolean publicFiles;
    @Override public void onCreate(Bundle b){super.onCreate(b);uiMode=b==null?null:b.getString("ui");publicFiles=b!=null&&"true".equals(b.getString("publicFiles"));manualTimeoutArgument=b==null?null:b.getString("manualTimeoutSeconds");start();}
    @Override public void onStart(){boolean passed=false;Bundle result=new Bundle();
        try{
            host=getTargetContext();run="a"+UUID.randomUUID().toString().replace("-","");
            if(uiMode!=null){runUi();passed=true;return;}
            Bundle ready=control("setup");setup=true;check(ready.getInt("fixtureUid")!=android.os.Process.myUid(),"fixture has independent real UID");
            IncomingDocumentTransfer copy=new IncomingDocumentTransfer(host,document("copy.bin"),tree("dst"),"application/octet-stream","copy.bin");
            check(IncomingTransfer.run(copy,new IncomingTransfer.Control(),(p,n)->{}).outcome==IncomingTransfer.Outcome.COPIED,"normal copy through real provider");
            check(Arrays.equals(read(document("copy.bin")),read(copy.destination)),"copy target bytes equal source, source retained");
            IncomingDocumentMove move=new IncomingDocumentMove(host,document("move.bin"),tree("src"),tree("dst"));
            check(IncomingNativeMove.run(move,new IncomingTransfer.Control())==IncomingNativeMove.Outcome.MOVED,"official moveDocument real provider success");
            check(Arrays.equals(read(move.destination),IncomingFixtureProvider.DATA),"moved bytes preserved");
            check(!exists(document("move.bin")),"source no longer in original location");
            IncomingDocumentMove readOnly=new IncomingDocumentMove(host,document("readonly.bin"),tree("src"),tree("dst"));
            check(IncomingNativeMove.run(readOnly,new IncomingTransfer.Control())==IncomingNativeMove.Outcome.UNAVAILABLE,"read only source rejected before move");
            check(exists(document("readonly.bin")),"read only source preserved");
            IncomingDocumentTransfer failed=new IncomingDocumentTransfer(host,document("copy.bin"),tree("fail"),"application/octet-stream","fail.bin");
            check(IncomingTransfer.run(failed,new IncomingTransfer.Control(),(p,n)->{}).outcome==IncomingTransfer.Outcome.FAILED,"write failure reported");
            check(Arrays.equals(read(document("copy.bin")),IncomingFixtureProvider.DATA),"write failure leaves source bytes intact");
            IncomingTransfer.Control cancelled=new IncomingTransfer.Control();
            IncomingDocumentTransfer cancelCopy=new IncomingDocumentTransfer(host,document("cancel.bin"),tree("dst"),"application/octet-stream","cancel.bin");
            check(IncomingTransfer.run(cancelCopy,cancelled,(p,n)->{if(p.equals("copy"))cancelled.cancel();}).outcome==IncomingTransfer.Outcome.CANCELLED,"copy cancellation acknowledged without source mutation");
            check(Arrays.equals(read(document("cancel.bin")),IncomingFixtureProvider.DATA),"cancel source retained");
            IncomingDocumentTransfer same=new IncomingDocumentTransfer(host,document("copy.bin"),tree("same"),"application/octet-stream","same.bin");
            check(IncomingTransfer.run(same,new IncomingTransfer.Control(),(p,n)->{}).outcome==IncomingTransfer.Outcome.SAME_FILE,"provider same-document alias rejected before write");
            check(Arrays.equals(read(document("copy.bin")),IncomingFixtureProvider.DATA),"same-document guard preserves source bytes");
            IncomingDocumentMove sameParent=new IncomingDocumentMove(host,document("copy.bin"),tree("src"),tree("src"));
            check(IncomingNativeMove.run(sameParent,new IncomingTransfer.Control())==IncomingNativeMove.Outcome.UNAVAILABLE,"same-parent move rejected");
            IncomingTransfer.Control noMove=new IncomingTransfer.Control();noMove.cancel();
            check(IncomingNativeMove.run(new IncomingDocumentMove(host,document("copy.bin"),tree("src"),tree("dst")),noMove)==IncomingNativeMove.Outcome.CANCELLED,"native move cancelled before submit");
            Uri verifiedSource=IncomingDocumentMove.sourceInParent(host,document("verified.bin"),tree("src"));
            check(!IncomingDocumentMove.supportsMove(host,verifiedSource)&&IncomingSourceAccess.deletable(host,verifiedSource),"delete-capable provider without native move accepted after tree authorization");
            boolean sameRejected=false;try{new IncomingVerifiedMove(host,verifiedSource,tree("src"),tree("src"),"application/octet-stream","same.bin");}catch(Exception expected){sameRejected=true;}
            check(sameRejected&&exists(document("verified.bin")),"verified move rejects same source and target folder");
            IncomingVerifiedMove verified=new IncomingVerifiedMove(host,verifiedSource,tree("src"),tree("dst"),"application/octet-stream","verified.bin");
            check(IncomingTransfer.move(verified,new IncomingTransfer.Control(),(p,n)->{}).outcome==IncomingTransfer.Outcome.MOVED,"verified move through actual provider");
            check(!exists(document("verified.bin"))&&Arrays.equals(read(verified.destination()),IncomingFixtureProvider.DATA),"source deleted only after target bytes verified");
            Uri rejectedSource=IncomingDocumentMove.sourceInParent(host,document("deletefail.bin"),tree("src"));
            IncomingVerifiedMove rejected=new IncomingVerifiedMove(host,rejectedSource,tree("src"),tree("dst"),"application/octet-stream","retained.bin");
            check(IncomingTransfer.move(rejected,new IncomingTransfer.Control(),(p,n)->{}).outcome==IncomingTransfer.Outcome.MOVE_UNCONFIRMED,"provider delete rejection never reported as moved");
            check(Arrays.equals(read(document("deletefail.bin")),IncomingFixtureProvider.DATA)&&Arrays.equals(read(rejected.destination()),IncomingFixtureProvider.DATA),"delete failure preserves source and verified copy");
            boolean denied=false;try{new IncomingVerifiedMove(host,document("readonly.bin"),tree("src"),tree("dst"),"application/octet-stream","denied.bin");}catch(Exception expected){denied=true;}
            check(denied&&exists(document("readonly.bin")),"readonly source cannot enter verified move");
            check(IncomingSourceAccess.publicFile(host,document("copy.bin"))==null,"provider private file never exposed as public path");
            Uri detached=DocumentsContract.buildDocumentUri(IncomingFixtureProvider.AUTHORITY,run+"/detached/verified.bin");
            Uri detachedTree=tree("detached");
            check(host.checkUriPermission(detachedTree,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    !=android.content.pm.PackageManager.PERMISSION_GRANTED,"single-file move has no source directory grant");
            check(IncomingSourceAccess.deletable(host,detached),"explicit single-document write and delete permission accepted");
            IncomingVerifiedMove direct=new IncomingVerifiedMove(host,detached,null,tree("dst"),"application/octet-stream","single.bin");
            IncomingTransfer.Result directResult=IncomingTransfer.move(direct,new IncomingTransfer.Control(),(p,n)->{});
            Bundle directState=control("inspect");
            log.append("SINGLE_DOCUMENT outcome=").append(directResult.outcome)
                    .append(" sourceExists=").append(directState.getBoolean("detachedSourceExists"))
                    .append(" readGrantAfterDelete=").append(host.checkUriPermission(detached,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    .append('\n');
            check(directResult.outcome==IncomingTransfer.Outcome.MOVED,"single-document authorized move needs no parent picker");
            check(!exists(detached)&&Arrays.equals(read(direct.destination()),IncomingFixtureProvider.DATA),"single-document move removes source after exact target verification");
            check(!directState.getBoolean("detachedSourceExists"),"independent provider confirms single-document original is physically absent");
            if(publicFiles){
                check(IncomingSourceAccess.allFiles(),"dedicated device all-files grant active");
                File local=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"jian-move-fixture-"+run+".bin");
                try{
                    try(FileOutputStream out=new FileOutputStream(local)){out.write(IncomingFixtureProvider.DATA);}
                    Uri uri=Uri.fromFile(local);
                    check(local.getCanonicalFile().equals(IncomingSourceAccess.publicFile(host,uri)),"public file location resolved by open-file identity");
                    check(IncomingSourceAccess.folderHint(local).toString().contains("primary%3ADownload"),"public parent maps to system directory hint");
                    IncomingVerifiedMove publicMove=new IncomingVerifiedMove(host,uri,null,tree("dst"),"application/octet-stream","public.bin");
                    check(IncomingTransfer.move(publicMove,new IncomingTransfer.Control(),(p,n)->{}).outcome==IncomingTransfer.Outcome.MOVED,"all-files authorized public source moves to SAF target");
                    check(!local.exists()&&Arrays.equals(read(publicMove.destination()),IncomingFixtureProvider.DATA),"public source removed only with byte-exact destination");
                }finally{if(local.exists())local.delete();}
            }
            passed=true;
        }catch(Throwable e){log.append("FAIL ").append(e.getClass().getSimpleName()).append(": ").append(e.getMessage()).append('\n');}
        finally{try{if(incomingPage!=null)runOnMainSync(()->incomingPage.finish());if(setup)control("cleanup");}catch(Exception e){passed=false;log.append("FAIL fixture cleanup\n");}log.append(passed?"A_INCOMING_TRANSFER_SUCCESS\n":"A_INCOMING_TRANSFER_FAILURE\n");result.putString("stream",log.toString());finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);}
    }
    /** Manual system-picker UI mode: no Activity-result injection or automatic button taps. */
    private void runUi()throws Exception{
        check("copy".equals(uiMode)||"move".equals(uiMode)||"single".equals(uiMode)||"unsupported".equals(uiMode),"known UI-only mode");
        int manualTimeoutSeconds=DEFAULT_MANUAL_TIMEOUT_SECONDS;
        if(manualTimeoutArgument!=null){
            manualTimeoutSeconds=Integer.parseInt(manualTimeoutArgument);
            if(manualTimeoutSeconds<1||manualTimeoutSeconds>MAX_MANUAL_TIMEOUT_SECONDS){
                throw new IllegalArgumentException("manualTimeoutSeconds must be between 1 and 600");
            }
        }
        ActivityMonitor monitor=addMonitor("cn.jianapp.IncomingFileActivity",null,false);
        try{
            Bundle ready=control("ui-"+uiMode);setup=true;
            check(ready.getInt("fixtureUid")!=android.os.Process.myUid(),"UI source opened from independent fixture UID");
            incomingPage=monitor.waitForActivityWithTimeout(10000);
            check(incomingPage!=null,"real exported IncomingFileActivity opened with read-only bare document URI");
            int mode=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            check(host.checkUriPermission(tree("src"),android.os.Process.myPid(),android.os.Process.myUid(),mode)!=android.content.pm.PackageManager.PERMISSION_GRANTED,
                    "source parent tree is NOT pregranted; real Picker must grant it");
            check(host.checkUriPermission(tree("dst"),android.os.Process.myPid(),android.os.Process.myUid(),mode)!=android.content.pm.PackageManager.PERMISSION_GRANTED,
                    "target tree is NOT pregranted; real Picker must grant it");
            File external=host.getExternalFilesDir(null);
            if(external==null)throw new IOException("External files directory unavailable");
            File directory=new File(external,"a-incoming-transfer/"+run);
            if(!directory.mkdirs())throw new IOException("Cannot create UI snapshot directory");
            AtomicFile currentUi=new AtomicFile(new File(directory,"ui-current.xml"));
            UiSnapshot snapshot=captureUi();
            writeSnapshot(currentUi,snapshot.xml);
            Bundle prompt=new Bundle();
            prompt.putString("stream","MANUAL_UI "+currentUi.getBaseFile().getAbsolutePath()+"\n");
            sendStatus(0,prompt);
            String expected="copy".equals(uiMode)?"复制完成，原文件保持不变。":"single".equals(uiMode)?"移动完成":"move".equals(uiMode)?"移动完成，已确认文件位于目标文件夹":"移动不可用";
            long deadline=SystemClock.elapsedRealtime()+manualTimeoutSeconds*1000L;
            while(!snapshot.text.contains(expected)&&SystemClock.elapsedRealtime()<deadline){
                SystemClock.sleep(500);
                UiSnapshot next=captureUi();
                if(!next.xml.equals(snapshot.xml))writeSnapshot(currentUi,next.xml);
                snapshot=next;
            }
            check(snapshot.text.contains(expected),"actual Incoming UI reached expected "+uiMode+" result after manual real picker interaction");
            log.append("UI_TEXT_BEGIN\n").append(snapshot.text).append("UI_TEXT_END\n");
            Bundle state=control("inspect");
            log.append("TARGET_INSPECT count=").append(state.getInt("targetCount"))
                    .append(" bytesMatch=").append(state.getBoolean("targetBytesMatch"));
            if(state.containsKey("targetFirstRead"))log.append(" firstRead=").append(state.getInt("targetFirstRead"));
            if(state.containsKey("targetReadError"))log.append(" readError=").append(state.getString("targetReadError"));
            log.append('\n').append(state.getString("targetDiagnostics","")).append('\n');
            if("copy".equals(uiMode)){
                check(state.getBoolean("copySourceExists"),"UI copy preserves source");
                check(state.getInt("targetCount")==1&&state.getBoolean("targetBytesMatch"),"UI copy created one verified matching target");
            }else if("move".equals(uiMode)||"single".equals(uiMode)){
                check(!state.getBoolean("single".equals(uiMode)?"verifiedSourceExists":"moveSourceExists"),"UI move removed original membership");
                check(state.getInt("targetCount")==1&&state.getBoolean("targetBytesMatch"),"UI move target bytes match");
            }else{
                check(state.getBoolean("readonlySourceExists")&&state.getInt("targetCount")==0,"unsupported UI does not silently move or copy");
            }
        }finally{removeMonitor(monitor);}
    }
    private static final class UiSnapshot {
        final String xml;
        final String text;

        UiSnapshot(String xml,String text){this.xml=xml;this.text=text;}
    }

    @SuppressWarnings("deprecation")
    private UiSnapshot captureUi()throws IOException{
        StringWriter output=new StringWriter();
        StringBuilder text=new StringBuilder();
        XmlSerializer xml=Xml.newSerializer();
        xml.setOutput(output);
        xml.startDocument("UTF-8",null);
        xml.startTag(null,"window");
        AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
        xml.attribute(null,"available",Boolean.toString(root!=null));
        if(root!=null){
            try{
                xml.attribute(null,"windowId",Integer.toString(root.getWindowId()));
                xml.attribute(null,"package",Objects.toString(root.getPackageName(),""));
                appendNodes(root,xml,text);
            }finally{root.recycle();}
        }
        xml.endTag(null,"window");
        xml.endDocument();
        return new UiSnapshot(output.toString(),text.toString());
    }

    @SuppressWarnings("deprecation")
    private static void appendNodes(AccessibilityNodeInfo node,XmlSerializer xml,StringBuilder text)throws IOException{
        boolean visible=node.isVisibleToUser();
        if(visible){
            Rect bounds=new Rect();
            node.getBoundsInScreen(bounds);
            CharSequence label=node.getText();
            xml.startTag(null,"node");
            xml.attribute(null,"text",Objects.toString(label,""));
            xml.attribute(null,"content-desc",Objects.toString(node.getContentDescription(),""));
            xml.attribute(null,"enabled",Boolean.toString(node.isEnabled()));
            xml.attribute(null,"clickable",Boolean.toString(node.isClickable()));
            xml.attribute(null,"bounds","["+bounds.left+","+bounds.top+"]["+bounds.right+","+bounds.bottom+"]");
            if(label!=null)text.append(label).append('\n');
        }
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null){
                try{appendNodes(child,xml,text);}finally{child.recycle();}
            }
        }
        if(visible)xml.endTag(null,"node");
    }

    private static void writeSnapshot(AtomicFile target,String xml)throws IOException{
        FileOutputStream output=target.startWrite();
        try{
            output.write(xml.getBytes(StandardCharsets.UTF_8));
            target.finishWrite(output);
        }catch(IOException|RuntimeException error){
            target.failWrite(output);
            throw error;
        }
    }
    private Uri tree(String name){return DocumentsContract.buildTreeDocumentUri(IncomingFixtureProvider.AUTHORITY,run+"/"+name);}
    private Uri document(String name){return DocumentsContract.buildDocumentUriUsingTree(tree("src"),run+"/src/"+name);}
    private byte[] read(Uri uri)throws Exception{try(InputStream in=host.getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){if(in==null)throw new IOException();byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1){out.write(b,0,n);if(out.size()>65536)throw new IOException();}return out.toByteArray();}}
    private boolean exists(Uri uri){try(android.database.Cursor c=host.getContentResolver().query(uri,null,null,null,null)){return c!=null&&c.moveToFirst();}catch(Exception missing){return false;}}
    private Bundle control(String operation)throws Exception{
        BlockingQueue<Bundle> responses=new LinkedBlockingQueue<>();ResultReceiver local=new ResultReceiver(new Handler(Looper.getMainLooper())){protected void onReceiveResult(int c,Bundle b){responses.offer(b);}};
        Parcel p=Parcel.obtain();ResultReceiver remote;try{local.writeToParcel(p,0);p.setDataPosition(0);remote=ResultReceiver.CREATOR.createFromParcel(p);}finally{p.recycle();}
        Intent intent=new Intent().setClassName(getContext().getPackageName(),"cn.jianapp.IncomingFixtureGrantActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("operation",operation).putExtra("run",run).putExtra("callback",remote);
        java.util.concurrent.atomic.AtomicReference<Throwable> error=new java.util.concurrent.atomic.AtomicReference<>();runOnMainSync(()->{try{host.startActivity(intent);}catch(Throwable e){error.set(e);}});if(error.get()!=null)throw new IllegalStateException(error.get());
        Bundle reply=responses.poll(15,TimeUnit.SECONDS);if(reply==null||!reply.getBoolean("ok"))throw new IllegalStateException("Fixture grant failed");return reply;
    }
    private void check(boolean ok,String label){if(!ok)throw new AssertionError(label);log.append("PASS ").append(label).append('\n');}
}
