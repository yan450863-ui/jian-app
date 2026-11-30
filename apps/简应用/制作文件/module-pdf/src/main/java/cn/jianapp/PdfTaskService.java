// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.net.Uri;
import cn.jianapp.contract.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;

/** One task in a dedicated native process. Existing :converter page service remains separate. */
public final class PdfTaskService extends Service {
    private static final int NOTIFICATION=7413;private static final String CHANNEL="pdf-tasks-v1";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private PdfTaskStore store;private volatile String taskId;private volatile long started;private volatile boolean done;
    private final Runnable watch=new Runnable(){public void run(){String id=taskId;if(done||id==null)return;try{
        if(store.cancelled(id)||SystemClock.elapsedRealtime()-started>180000||!store.withinOutputBudget(id)){killOwnProcess();return;}
    }catch(IOException invalid){killOwnProcess();return;}main.postDelayed(this,200);}};
    @Override public void onCreate(){super.onCreate();store=new PdfTaskStore(this);getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Word 转 PDF 任务",NotificationManager.IMPORTANCE_LOW));}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String id=intent==null?null:intent.getStringExtra("taskId");
        if(!PdfTaskStore.validId(id)){stopSelf();return START_NOT_STICKY;}
        if(taskId!=null){return START_NOT_STICKY;} // A second request must never redirect/kill a different job.
        taskId=id;started=SystemClock.elapsedRealtime();
        try{Notification notification=new Notification.Builder(this,CHANNEL).setSmallIcon(AppIcons.resource("pdf")).setContentTitle("简应用 · Word 转 PDF")
                .setContentText("正在处理已授权文档").setOnlyAlertOnce(true).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build();
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(NOTIFICATION,notification);
        }catch(RuntimeException denied){killOwnProcess();return START_NOT_STICKY;}
        main.post(watch);worker.execute(()->run(id));return START_NOT_STICKY;
    }
    private PdfTaskStore.Lease acquireRunLock(String id)throws IOException{
        long until=SystemClock.elapsedRealtime()+5000;
        while(SystemClock.elapsedRealtime()<until){PdfTaskStore.Lease lease=store.lock(id);if(lease!=null)return lease;SystemClock.sleep(20);}
        throw new IOException("PDF task lock busy");
    }
    private void run(String id){
        try(PdfTaskStore.Lease lease=acquireRunLock(id)){
            PdfTaskStore.Record record=store.read(id);if(record.state.terminal())return;
            try{
                check(id);store.terminal(record,TaskState.RUNNING,ErrorCode.OK,"正在准备Word文档");
                ModuleRuntime.pdfBusy(this,true);
                try{
                    File input=store.file(id,"input."+record.format);
                    try(InputStream in=getContentResolver().openInputStream(Uri.parse(record.input));FileOutputStream out=new FileOutputStream(input)){
                        if(in==null)throw new IOException();byte[] bytes=new byte[65536];long size=0;int n;
                        while((n=in.read(bytes))!=-1){check(id);size+=n;if(size>PdfTaskStore.MAX_INPUT||input.getParentFile().getUsableSpace()<32L*1024*1024+n)throw new IOException();out.write(bytes,0,n);}if(size==0)throw new IOException();out.getFD().sync();
                    }
                    check(id);if(store.outputs()>=PdfTaskStore.MAX_TOTAL)throw new IOException();
                    File partial=store.file(id,"partial.pdf");
                    OfflineConverter.convert(this,input,partial,text->{try{check(id);record.message="正在离线排版并转换PDF";store.write(record);}catch(IOException failure){throw new IllegalStateException(failure);}});
                    check(id);if(partial.length()>PdfTaskStore.MAX_OUTPUT||store.outputs()+partial.length()>PdfTaskStore.MAX_TOTAL)throw new IOException();
                    Files.move(partial.toPath(),store.file(id,"result.pdf").toPath(),StandardCopyOption.ATOMIC_MOVE);
                    store.terminal(record,TaskState.COMPLETED,ErrorCode.OK,"PDF已生成并验证，来源文档保留。");
                }finally{ModuleRuntime.pdfBusy(this,false);}
            }catch(Throwable failure){
                boolean cancelled=store.cancelled(id);
                store.terminal(record,cancelled?TaskState.CANCELLED:TaskState.FAILED,cancelled?ErrorCode.OK:ErrorCode.TASK_FAILED,
                        cancelled?"转换已取消，未发布半成品。":"Word转换失败，请检查格式、模块资源、来源完整性和空间。");
            }finally{store.cleanup(record);}
        }catch(Exception unavailable){ /* Parent reconciles nonterminal record after the process/lock ends. */ }
        finally{done=true;main.post(this::killOwnProcess);}
    }
    private void check(String id)throws IOException{if(store.cancelled(id))throw new IOException("cancelled");}
    private void killOwnProcess(){
        // This service is manifest-pinned to :pdf_tasks. Never terminate the host or the page converter.
        String name=null;if(Build.VERSION.SDK_INT>=28)name=Application.getProcessName();else{java.util.List<ActivityManager.RunningAppProcessInfo> ps=getSystemService(ActivityManager.class).getRunningAppProcesses();if(ps!=null)for(ActivityManager.RunningAppProcessInfo p:ps)if(p.pid==android.os.Process.myPid())name=p.processName;}
        main.removeCallbacks(watch);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
        if((getPackageName()+":pdf_tasks").equals(name))android.os.Process.killProcess(android.os.Process.myPid());
    }
    @Override public void onTimeout(int id,int type){killOwnProcess();}
    @Override public void onDestroy(){main.removeCallbacks(watch);worker.shutdown();super.onDestroy();if(!done&&taskId!=null)killOwnProcess();}
    @Override public IBinder onBind(Intent intent){return null;}
}
