// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.*;
import android.app.*;
import android.net.Uri;
import android.os.*;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.ModuleHost;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** Main-process coordinator. Never loads LibreOffice; terminal signals follow release of the child run lock. */
public final class PdfTasks {
    private static PdfTasks instance;
    private final Context context;private final PdfTaskStore store;
    private final ScheduledExecutorService io=Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"pdf-task-coordinator"));
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<String,PdfTaskStore.Record> records=new LinkedHashMap<>();
    private final Map<String,Long> starting=new HashMap<>();
    private volatile ModuleHost host;private volatile boolean ready;
    private boolean polling;
    public static synchronized PdfTasks get(Context context){if(instance==null)instance=new PdfTasks(context.getApplicationContext());return instance;}
    private PdfTasks(Context context){this.context=context;store=new PdfTaskStore(context);io.execute(this::restore);}
    public void configure(ModuleHost host){this.host=Objects.requireNonNull(host);io.execute(()->{for(PdfTaskStore.Record r:snapshot())notifyHost(r);});}
    public boolean ready(){return ready&&host!=null;}
    public static final class Item{
        public final String id,message;public final TaskState state;public final boolean deleted;
        Item(PdfTaskStore.Record r){id=r.id;message=r.message;state=r.state;deleted=r.deleted;}
    }
    public synchronized List<Item> list(){List<Item> list=new ArrayList<>();for(PdfTaskStore.Record r:records.values())list.add(new Item(r));Collections.reverse(list);return list;}
    private synchronized List<PdfTaskStore.Record> snapshot(){return new ArrayList<>(records.values());}
    private boolean taskProcessAlive(){
        List<ActivityManager.RunningAppProcessInfo> processes=context.getSystemService(ActivityManager.class).getRunningAppProcesses();
        if(processes!=null)for(ActivityManager.RunningAppProcessInfo process:processes)if(process.uid==android.os.Process.myUid()&&(context.getPackageName()+":pdf_tasks").equals(process.processName))return true;
        return false;
    }
    synchronized TaskUpdate start(String id,Request request){
        if(!PdfTaskStore.validId(id)||!RequestValidator.validInput(request,PdfModule.capability(context)))return TaskUpdate.failed(ErrorCode.INVALID_INPUT,"Word转换参数无效。");
        String prefix="content://"+context.getPackageName()+".ecosystem.inputs/"+id;
        if(!prefix.equals(request.input))return TaskUpdate.failed(ErrorCode.URI_PERMISSION_DENIED,"Word转换需要当前任务的受控输入。");
        if(!ready())return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE,"PDF任务恢复中。");
        PdfTaskStore.Record prior=records.get(id);if(prior!=null)return prior.update(context);
        if(records.size()>=128||taskProcessAlive()||records.values().stream().anyMatch(r->!r.state.terminal()))return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE,"已有PDF任务或记录已达128项，请稍后重试。");
        PdfTaskStore.Record r=new PdfTaskStore.Record(id,request.input,request.parameters.get("format"),System.currentTimeMillis());records.put(id,r);starting.put(id,SystemClock.elapsedRealtime());
        io.execute(()->{
            try(PdfTaskStore.Lease lease=store.lock(id)){if(lease==null)throw new IOException();store.write(r);}
            catch(IOException failure){failAdmission(r);return;}
            main.post(()->{
                try{context.startForegroundService(new Intent(context,PdfTaskService.class).putExtra("taskId",id));}
                catch(RuntimeException denied){io.execute(()->{synchronized(PdfTasks.this){starting.remove(id);}reconcile(id,true);});}
            });
            schedulePoll();
        });
        return r.update(context);
    }
    private void failAdmission(PdfTaskStore.Record r){synchronized(this){starting.remove(r.id);r.state=TaskState.FAILED;r.error=ErrorCode.TASK_FAILED;r.message="无法保存PDF任务，未启动引擎。";}notifyHost(r);}
    synchronized TaskUpdate status(String id){PdfTaskStore.Record r=records.get(id);if(r==null)return TaskUpdate.failed(ErrorCode.TASK_NOT_FOUND,"PDF任务记录不存在，未自动重做。");if(!r.state.terminal())schedulePoll();return r.update(context);}
    public synchronized void cancel(String id){PdfTaskStore.Record r=records.get(id);if(r==null||r.state.terminal())return;
        try{store.cancel(id);schedulePoll();}catch(IOException failed){throw new IllegalStateException("PDF cancellation could not be recorded",failed);}
    }
    private synchronized void schedulePoll(){if(polling)return;polling=true;io.schedule(()->{synchronized(PdfTasks.this){polling=false;}for(PdfTaskStore.Record r:snapshot())if(!r.state.terminal())reconcile(r.id,false);if(snapshot().stream().anyMatch(r->!r.state.terminal()))schedulePoll();},250,TimeUnit.MILLISECONDS);}
    private void restore(){
        try{
            for(String id:store.ids()){
                PdfTaskStore.Record provisional=new PdfTaskStore.Record(id,"content://"+context.getPackageName()+".ecosystem.inputs/"+id,"docx",0);
                synchronized(this){records.put(id,provisional);}reconcile(id,true);
            }
            ready=true;if(snapshot().stream().anyMatch(r->!r.state.terminal()))schedulePoll();
        }catch(Exception failed){ready=false;}
    }
    private void reconcile(String id,boolean recovering){
        try(PdfTaskStore.Lease lease=store.lock(id)){
            if(lease==null){synchronized(this){starting.remove(id);PdfTaskStore.Record r=records.get(id);if(r!=null){r.state=TaskState.RUNNING;r.message="独立进程正在转换Word";}}return;}
            PdfTaskStore.Record actual;
            try{actual=store.read(id);}catch(IOException damaged){actual=new PdfTaskStore.Record(id,"","docx",0);store.terminal(actual,TaskState.FAILED,ErrorCode.TASK_FAILED,"PDF任务记录不完整，未自动重做。");}
            if(!actual.state.terminal()){
                Long start;synchronized(this){start=starting.get(id);}
                if(!recovering&&start!=null&&SystemClock.elapsedRealtime()-start<15000)return;
                if(actual.state==TaskState.ACCEPTED&&taskProcessAlive()&&System.currentTimeMillis()-actual.created<15000)return;
                boolean cancelled=store.cancelled(id);
                store.terminal(actual,cancelled?TaskState.CANCELLED:TaskState.FAILED,cancelled?ErrorCode.OK:ErrorCode.TASK_FAILED,
                        cancelled?"PDF任务已停止，取消完成。":"转换进程已中断或未启动，未自动重做。请重新发起任务。");
            }
            store.cleanup(actual);
            synchronized(this){starting.remove(id);records.put(id,actual);}notifyHost(actual);
        }catch(IOException unavailable){ /* Keep nonterminal and retry; never release uncertain input/lease. */ }
    }
    private void notifyHost(PdfTaskStore.Record r){ModuleHost port=host;if(port!=null&&r.state.terminal())port.recordUpdate(r.id,r.update(context));}
    File output(String id)throws FileNotFoundException{
        try{PdfTaskStore.Record r;synchronized(this){r=records.get(id);if(!ready||r==null||r.state!=TaskState.COMPLETED||r.deleted)throw new IOException();}
            try(PdfTaskStore.Lease lease=store.lock(id)){if(lease==null)throw new IOException();File f=store.file(id,"result.pdf");if(!f.isFile()||f.length()==0)throw new IOException();return f;}
        }catch(IOException invalid){throw new FileNotFoundException("Completed PDF task output unavailable");}
    }
    public Uri uri(String id){if(!PdfTaskStore.validId(id))throw new IllegalArgumentException();return new Uri.Builder().scheme("content").authority(context.getPackageName()+".pdf.tasks").appendPath(id).build();}
    public void deleteResult(String id){io.execute(()->{try(PdfTaskStore.Lease lease=store.lock(id)){if(lease==null)return;PdfTaskStore.Record r=store.read(id);if(!r.state.terminal())return;context.revokeUriPermission(uri(id),Intent.FLAG_GRANT_READ_URI_PERMISSION);Files.deleteIfExists(store.file(id,"result.pdf").toPath());r.deleted=true;r.message="结果已由用户删除";store.write(r);synchronized(this){records.put(id,r);}}catch(IOException failed){/* Result remains as last confirmed. */}});}
}
