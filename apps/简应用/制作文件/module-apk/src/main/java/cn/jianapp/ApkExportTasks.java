// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.ModuleHost;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Application-owned APK jobs. Existing ApkExporter remains the only byte-copy/split implementation. */
public final class ApkExportTasks {
    private static final long MAX_PACKAGE = 512L * 1024 * 1024, MAX_OUTPUTS = 1024L * 1024 * 1024, RESERVE = 32L * 1024 * 1024;
    private static ApkExportTasks instance;
    private final Context context;
    private final File root;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "apk-export-tasks"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final CountDownLatch recovered = new CountDownLatch(1);
    private volatile ModuleHost host;
    private volatile boolean ready;
    private static final class Job {
        final String id, packageName; final long version, created;
        final AtomicBoolean cancel = new AtomicBoolean();
        TaskState state = TaskState.ACCEPTED; ErrorCode error = ErrorCode.OK;
        String message = "等待导出", fileName = "安装包.apk", mime = "application/vnd.android.package-archive";
        int progress = -1; boolean launched, deleted;
        TaskUpdate pendingTerminal;
        Job(String id, String pkg, long version, long created) { this.id = id; packageName = pkg; this.version = version; this.created = created; }
    }
    public static final class Item {
        public final String id, packageName, message, fileName, mime;
        public final TaskState state; public final int progress; public final boolean deleted;
        Item(Job job) { id=job.id; packageName=job.packageName; message=job.message; fileName=job.fileName; mime=job.mime; state=job.state; progress=job.progress; deleted=job.deleted; }
    }
    public static synchronized ApkExportTasks get(Context context) {
        if (instance == null) instance = new ApkExportTasks(context.getApplicationContext()); return instance;
    }
    private ApkExportTasks(Context context) {
        this.context = context;
        try { root = new File(context.getNoBackupFilesDir().getCanonicalFile(), "apk-export-v1"); }
        catch(IOException unavailable) { throw new IllegalStateException("APK storage unavailable"); }
        io.execute(this::restore);
    }
    public void configure(ModuleHost host) { this.host = Objects.requireNonNull(host); io.execute(() -> { for (Job job : snapshot()) notifyHost(job); }); }
    public boolean ready() { return ready && host != null; }
    public synchronized List<Item> list() { List<Item> result = new ArrayList<>(); for (Job job : jobs.values()) result.add(new Item(job)); Collections.reverse(result); return result; }
    private synchronized List<Job> snapshot() { return new ArrayList<>(jobs.values()); }
    public synchronized Item item(String id) { Job job=jobs.get(id); return job == null ? null : new Item(job); }
    public synchronized boolean active() { for (Job job:jobs.values()) if (!job.state.terminal() && job.pendingTerminal == null) return true; return false; }

    synchronized TaskUpdate start(String id, Request request) {
        if (!validId(id) || !RequestValidator.validInput(request, ApkModule.capability(context))) return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "安装包导出参数无效。");
        if (!ready()) return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "导出记录恢复中。");
        if (jobs.containsKey(id)) return update(jobs.get(id));
        if (active() || jobs.values().stream().anyMatch(job -> job.pendingTerminal != null) || jobs.size() >= 128)
            return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "已有导出任务、状态待保存，或任务记录达到128项上限。");
        Job job = new Job(id, request.parameters.get("packageName"), Long.parseLong(request.parameters.get("versionCode")), System.currentTimeMillis());
        jobs.put(id, job);
        io.execute(() -> {
            try { save(job); }
            catch (IOException failure) { finish(job, TaskState.FAILED, ErrorCode.TASK_FAILED, "无法保存导出任务，尚未读取安装包。"); return; }
            main.post(() -> {
                try { context.startForegroundService(new Intent(context, ApkExportService.class).putExtra("taskId", id)); }
                catch (RuntimeException denied) { io.execute(() -> finish(job, TaskState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, "系统不允许启动后台导出，请保持应用前台后重试。")); }
            });
        });
        return update(job);
    }
    synchronized TaskUpdate status(String id) {
        Job job=jobs.get(id);
        if (job == null) return TaskUpdate.failed(ErrorCode.TASK_NOT_FOUND, "导出记录不存在，未自动重复执行。");
        if (job.pendingTerminal != null) { TaskUpdate terminal=job.pendingTerminal; io.execute(() -> finish(job, terminal.state, terminal.errorCode, terminal.message)); }
        return update(job);
    }
    public synchronized void cancel(String id) {
        Job job=jobs.get(id); if (job == null || job.state.terminal()) return;
        if (job.pendingTerminal != null) throw new UnsupportedOperationException("Export has finished and is committing metadata");
        job.cancel.set(true); job.message="正在取消，等待导出关闭…";
    }
    synchronized void stopServiceWork() { for(Job job:jobs.values()) if(!job.state.terminal()) job.cancel.set(true); }
    synchronized void execute(String id) {
        Job job=jobs.get(id); if(job==null || job.state.terminal() || job.launched) return;
        job.launched=true; io.execute(() -> run(job));
    }
    void serviceRejected(String id) { io.execute(() -> { Job job; synchronized(this){job=jobs.get(id);} if(job!=null && !job.launched) finish(job, TaskState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, "前台服务无法启动，未导出安装包。"); }); }
    private void run(Job job) {
        try {
            check(job);
            ApkExporter.Snapshot installed = ApkExporter.inspect(context.getPackageManager(), job.packageName);
            if (installed.versionCode != job.version) throw new IOException("已安装版本变化，请重新确认版本号。");
            if (installed.totalBytes > MAX_PACKAGE || retainedBytes() + installed.totalBytes + 1024*1024 > MAX_OUTPUTS) throw new IOException("导出超过512MiB单包或1GiB结果上限，请先在导出页面保存并删除旧结果。");
            File directory = directory(job.id); if (directory.getUsableSpace() < installed.totalBytes + RESERVE) throw new IOException("可用空间不足，未开始导出。");
            synchronized(this) { job.fileName=installed.fileName(); job.mime=installed.mime(); job.state=TaskState.RUNNING; job.message="正在导出安装包"; save(job); }
            File partial = file(job.id, "output.partial");
            try (FileOutputStream out = new FileOutputStream(partial)) {
                // Split ZIP closes its output; retain descriptor ownership here for fsync.
                OutputStream owned = new FilterOutputStream(out) {
                    private long written;
                    private void budget(int length)throws IOException{
                        check(job);if(length<0||written>MAX_PACKAGE+1024*1024-length)throw new IOException("APK output exceeds limit");
                        written+=length;
                    }
                    @Override public void write(int value)throws IOException{budget(1);out.write(value);}
                    @Override public void write(byte[] bytes,int offset,int length)throws IOException{budget(length);out.write(bytes,offset,length);}
                    @Override public void close() throws IOException { flush(); }
                };
                ApkExporter.write(installed, owned, job.cancel, (done,total) -> {
                    synchronized(ApkExportTasks.this) { job.progress=(int)Math.min(99, done*100.0/Math.max(1,total)); }
                });
                out.getFD().sync();
            }
            ApkExporter.assertUnchanged(context.getPackageManager(), installed); check(job);
            synchronized(this) {
                check(job);
                if (partial.length() > MAX_PACKAGE + 1024*1024 || retainedBytes()+partial.length()>MAX_OUTPUTS) throw new IOException("导出结果超过存储上限。");
                Files.move(partial.toPath(), file(job.id,"result.bin").toPath(), StandardCopyOption.ATOMIC_MOVE);
                finish(job, TaskState.COMPLETED, ErrorCode.OK, "安装包已导出，原始签名与全部split保留；不包含应用数据。");
            }
        } catch(CancellationException stopped) { finish(job,TaskState.CANCELLED,ErrorCode.OK,"导出已取消，未发布半成品。"); }
        catch(Exception failure) { finish(job,TaskState.FAILED,ErrorCode.TASK_FAILED,"导出失败，请核对应用版本、可读安装文件与可用空间；未发布半成品。"); }
        finally { cleanup(job); }
    }
    private synchronized void finish(Job job, TaskState state, ErrorCode error, String message) {
        if (job.state.terminal()) return;
        TaskState oldState=job.state; ErrorCode oldError=job.error; int oldProgress=job.progress;
        job.state=state; job.error=error; job.message=message; job.progress=state==TaskState.COMPLETED?100:-1;
        try { save(job); job.pendingTerminal=null; }
        catch(IOException failure) { job.state=oldState; job.error=oldError; job.progress=oldProgress; job.message="导出状态尚未保存，请稍后查询。"; job.pendingTerminal=new TaskUpdate(state,-1,error,message,null,null); return; }
        notifyHost(job);
    }
    private void notifyHost(Job job) { ModuleHost sink=host; if(sink!=null) sink.recordUpdate(job.id,update(job)); }
    private synchronized TaskUpdate update(Job job) {
        Map<String,String> result=new LinkedHashMap<>();
        if(job.state==TaskState.COMPLETED && !job.deleted) { result.put("uri",uri(job.id).toString()); result.put("mimeType",job.mime); result.put("fileName",job.fileName); }
        return new TaskUpdate(job.state,job.progress,job.error,job.message,job.id,result);
    }
    public Uri uri(String id) { if(!validId(id)) throw new IllegalArgumentException(); return new Uri.Builder().scheme("content").authority(context.getPackageName()+".apk.outputs").appendPath(id).build(); }
    File output(String id) throws FileNotFoundException {
        try { if(!recovered.await(5,TimeUnit.SECONDS)) throw new IOException(); synchronized(this) {
            Job job=jobs.get(id); if(!ready || job==null || job.state!=TaskState.COMPLETED || job.deleted) throw new IOException();
            File result=file(id,"result.bin"); if(!result.isFile() || result.length()==0) throw new IOException(); return result;
        }} catch(Exception failure){throw new FileNotFoundException("Committed APK output unavailable");}
    }
    public void deleteResult(String id) { io.execute(() -> { synchronized(this) {
        Job job=jobs.get(id); if(job==null || !job.state.terminal() || job.deleted) return;
        try { context.revokeUriPermission(uri(id),Intent.FLAG_GRANT_READ_URI_PERMISSION); Files.deleteIfExists(file(id,"result.bin").toPath()); job.deleted=true; job.message="结果已由用户删除"; save(job); }
        catch(IOException failure){job.message="删除结果未完成，请稍后重试。";}
    }}); }
    private static void check(Job job) { if(job.cancel.get() || Thread.currentThread().isInterrupted()) throw new CancellationException(); }
    private static boolean validId(String id) {return id!=null && id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");}
    private File directory(String id) throws IOException {
        if(!validId(id)) throw new IOException();
        File canonicalRoot=root.getCanonicalFile(); if(!canonicalRoot.equals(root.getAbsoluteFile())) throw new IOException();
        File directory=new File(root,id); if(!directory.getCanonicalFile().equals(directory.getAbsoluteFile())) throw new IOException();
        if(!directory.isDirectory() && !directory.mkdirs()) throw new IOException(); return directory;
    }
    private File file(String id,String name) throws IOException { File directory=directory(id), value=new File(directory,name); if(!value.getCanonicalFile().equals(value.getAbsoluteFile())) throw new IOException(); return value; }
    private long retainedBytes() throws IOException { long bytes=0; for(Job job:snapshot()){ File output=file(job.id,"result.bin"); if(output.isFile()) bytes=Math.addExact(bytes,output.length()); } return bytes; }
    private synchronized void save(Job job) throws IOException {
        AtomicFile record=new AtomicFile(file(job.id,"record.json")); FileOutputStream out=null;
        try {
            JSONObject json=new JSONObject().put("id",job.id).put("package",job.packageName).put("version",job.version).put("created",job.created)
                    .put("state",job.state.name()).put("error",job.error.name()).put("progress",job.progress).put("message",job.message)
                    .put("fileName",job.fileName).put("mime",job.mime).put("deleted",job.deleted);
            out=record.startWrite();out.write(json.toString().getBytes(StandardCharsets.UTF_8));record.finishWrite(out);
        } catch(Exception failure){if(out!=null)record.failWrite(out);throw new IOException("Cannot save APK task",failure);}
    }
    private void restore() {
        try {
            if(!root.isDirectory() && !root.mkdirs()) throw new IOException();
            File[] directories=root.listFiles();if(directories==null || directories.length>128)throw new IOException();
            for(File directory:directories) {
                if(!validId(directory.getName()) || !directory.isDirectory())throw new IOException();
                String id=directory.getName(); Job job;
                try {
                    AtomicFile record=new AtomicFile(file(id,"record.json"));byte[] bytes;
                    try(InputStream in=record.openRead();ByteArrayOutputStream buffer=new ByteArrayOutputStream()){
                        byte[] block=new byte[1024];int n;while((n=in.read(block))!=-1){if(buffer.size()+n>8192)throw new IOException();buffer.write(block,0,n);}bytes=buffer.toByteArray();
                    }
                    JSONObject json=new JSONObject(new String(bytes,StandardCharsets.UTF_8));if(!id.equals(json.getString("id")))throw new IOException();
                    job=new Job(id,json.getString("package"),json.getLong("version"),json.getLong("created"));
                    job.state=TaskState.valueOf(json.getString("state"));job.error=ErrorCode.valueOf(json.getString("error"));job.progress=json.getInt("progress");
                    job.message=json.getString("message");job.fileName=json.getString("fileName");job.mime=json.getString("mime");job.deleted=json.optBoolean("deleted");
                    if(!RequestValidator.validResult(Map.of("fileName",job.fileName,"mimeType",job.mime)))throw new IOException();
                    new TaskUpdate(job.state,job.progress,job.error,job.message,id,null);
                }catch(Exception damaged){job=new Job(id,"unknown",0,0);job.state=TaskState.FAILED;job.error=ErrorCode.TASK_FAILED;job.message="导出记录不完整，未自动重试。";}
                if(!job.state.terminal()){job.state=TaskState.FAILED;job.error=ErrorCode.TASK_FAILED;job.progress=-1;job.message="上次导出被进程退出中断，未自动重试。";}
                synchronized(this){jobs.put(id,job);save(job);} cleanup(job);
            }
            ready=true;for(Job job:snapshot())notifyHost(job);
        }catch(Exception failure){ready=false;}finally{recovered.countDown();}
    }
    private void cleanup(Job job) { synchronized(this) { try {
        Files.deleteIfExists(file(job.id,"output.partial").toPath());
        if(job.state==TaskState.FAILED || job.state==TaskState.CANCELLED) Files.deleteIfExists(file(job.id,"result.bin").toPath());
    }catch(IOException ignored){ /* Retry only these private files on next recovery. */ } } }
}
