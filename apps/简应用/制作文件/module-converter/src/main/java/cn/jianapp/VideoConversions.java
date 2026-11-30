package cn.jianapp;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.util.AtomicFile;
import cn.jianapp.contract.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.*;

/** One worker and durable records, keyed by A's UUID. No app-module dependency. */
public final class VideoConversions {
    public interface UpdateSink { void recordUpdate(String taskId, TaskUpdate update); }
    public interface HostStarter { Response dispatchFromHostUi(Activity activity, Request request) throws Exception; }
    private static volatile VideoConversions instance;
    public static VideoConversions get(Context context) {
        if (instance == null) synchronized (VideoConversions.class) {
            if (instance == null) instance = new VideoConversions(context.getApplicationContext());
        }
        return instance;
    }
    public static final class Item {
        public final String id, format, message, mime, fileName;
        public final TaskState state;
        public final int progress;
        public final Uri uri;
        private Item(Job job, VideoConversions owner) {
            id = job.id; format = job.format; message = job.message; state = job.state; progress = job.progress;
            mime = VideoConvertPolicy.mime(format, job.audioOnly); fileName = "转换结果." + format;
            uri = state == TaskState.COMPLETED && !job.deleted ? owner.uri(id) : null;
        }
    }
    private static final class Job {
        final String id, input, format;
        final boolean audioOnly;
        final long created;
        TaskState state = TaskState.ACCEPTED;
        int progress = -1;
        String message = "等待开始", error = ErrorCode.OK.name();
        final VideoConvertEngine.Control control = new VideoConvertEngine.Control();
        ModuleLifecycleGate.Lease videoLease, biliLease;
        boolean launched;
        boolean deleted;
        Job(String id, String input, String format, boolean audioOnly, long created) {
            this.id = id; this.input = input; this.format = format; this.audioOnly = audioOnly; this.created = created;
        }
    }
    private final Context context;
    private final File root;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "video-convert-worker"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedHashMap<String, Job> jobs = new LinkedHashMap<>();
    private volatile boolean ready;
    private final CountDownLatch recovered = new CountDownLatch(1);
    private volatile UpdateSink sink;
    private volatile HostStarter starter;
    private volatile String userMessage = "";
    private volatile Runnable idleListener;
    private VideoConversions(Context context) {
        this.context = context;
        root = new File(context.getNoBackupFilesDir(), "video-convert-v1");
        io.execute(this::restore);
    }
    /** Call once in Application.onCreate; terminal records are replayed for missed host callbacks. */
    public void configure(UpdateSink updateSink, HostStarter hostStarter) {
        sink = Objects.requireNonNull(updateSink); starter = hostStarter;
        io.execute(() -> { for (Job job : snapshotJobs()) if (job.state.terminal()) notifyHost(job); });
    }
    public boolean isReady() { return ready && sink != null; }
    boolean isRestored() { return ready; }
    public boolean userEntryAvailable() { return isReady() && starter != null; }
    public String userMessage() { return userMessage; }
    public void startFromUser(Activity activity, Request request) {
        HostStarter bridge = starter;
        if (!userEntryAvailable()) throw new IllegalStateException();
        userMessage = "正在准备文件，请保留当前页面…";
        // A stages URI on its own worker. Never block the UI or reenter it from handler callbacks.
        Thread dispatch = new Thread(() -> {
            try {
                Response response = bridge.dispatchFromHostUi(activity, request);
                userMessage = response.errorCode != ErrorCode.OK || response.task == null
                        ? "未能建立转换任务，请检查模块、文件授权和剩余空间后重试。"
                        : response.task.state == TaskState.FAILED ? response.task.message : "任务已提交，可在下方查看进度。";
            } catch (Exception e) { userMessage = "无法提交转换任务，请重新选择文件后重试。"; }
        }, "video-convert-user-request");
        dispatch.start();
    }
    public synchronized List<Item> list() {
        ArrayList<Item> result = new ArrayList<>();
        ArrayList<Job> all = new ArrayList<>(jobs.values());
        all.sort((a,b) -> Long.compare(b.created, a.created));
        for (Job job : all) { result.add(new Item(job, this)); if (result.size() == 20) break; }
        return result;
    }
    private synchronized List<Job> snapshotJobs() { return new ArrayList<>(jobs.values()); }
    synchronized TaskUpdate start(String id, Request request) {
        try {
            if (!Protocol.VIDEO_CONVERT.equals(request.capabilityId)) throw new IllegalArgumentException();
            VideoConvertPolicy.checkInput(id, request.input, context.getPackageName() + ".ecosystem.inputs");
            String format = VideoConvertPolicy.format(request.parameters);
            boolean audio = VideoConvertPolicy.audioOnly(format, request.parameters);
            if (!isReady()) return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "转换任务状态正在恢复或尚未接入，请稍后重试。");
            Job existing = jobs.get(id);
            if (existing != null) return existing.input.equals(request.input) && existing.format.equals(format) && existing.audioOnly == audio
                    ? update(existing) : TaskUpdate.failed(ErrorCode.REQUEST_CONFLICT, "任务编号已被不同的转换请求使用。");
            for (Job job : jobs.values()) if (!job.state.terminal())
                return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "已有转换任务，请完成或取消后再开始。");
            ModuleLifecycleGate.Lease video = ModuleRuntime.tryUseModule("video");
            if (video == null) return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "视频模块正在更新，请稍后重试。");
            ModuleLifecycleGate.Lease bili = ModuleRuntime.tryUseModule("bili");
            if (bili == null) { video.close(); return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "视频引擎正在更新，请稍后重试。"); }
            // ModuleRuntime may choose either signed package by revision, so protect both.
            if ((!ModuleDataStore.installed(context, "video") && !ModuleDataStore.installed(context, "bili"))
                    || ModuleRuntime.needsRestart("video") || ModuleRuntime.needsRestart("bili")) {
                video.close(); bili.close();
                return TaskUpdate.failed(ErrorCode.MODULE_NOT_INSTALLED, "请安装视频或 B 站引擎模块；引擎更新后需重新打开简应用。");
            }
            Job job = new Job(id, request.input, format, audio, System.currentTimeMillis());
            job.videoLease = video; job.biliLease = bili; jobs.put(id, job);
            io.execute(() -> {
                try { save(job); }
                catch (Exception e) { finish(job, TaskState.FAILED, ErrorCode.TASK_FAILED, "无法保存任务记录，请检查剩余空间。"); return; }
                main.post(() -> {
                    try { context.startForegroundService(new Intent(context, VideoConvertService.class).putExtra("taskId", id)); }
                    catch (RuntimeException e) { io.execute(() -> finish(job, TaskState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE,
                            "系统未允许开始后台转换，请保持应用可见后重新发起。")); }
                });
            });
            return update(job);
        } catch (IllegalArgumentException | NullPointerException e) {
            return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "转换参数无效，必须使用当前任务的受控媒体输入。");
        }
    }
    synchronized TaskUpdate status(String id) {
        if (!ready) return new TaskUpdate(TaskState.ACCEPTED, -1, ErrorCode.OK, "正在恢复转换记录", id, null);
        Job job = jobs.get(id);
        if (job != null) return update(job);
        return ready ? TaskUpdate.failed(ErrorCode.TASK_NOT_FOUND, "转换记录不存在，未自动重复执行。")
                : new TaskUpdate(TaskState.ACCEPTED, -1, ErrorCode.OK, "正在恢复转换记录", id, null);
    }
    public synchronized void cancel(String id) {
        Job job = jobs.get(id);
        if (job != null && !job.state.terminal()) { job.control.cancel.set(true); job.message = "正在取消，等待引擎停止…"; }
    }
    /** Only called after the workbench's explicit delete confirmation; keep the UUID tombstone. */
    public void deleteResult(String id) {
        io.execute(() -> {
            synchronized (VideoConversions.this) {
                Job job = jobs.get(id);
                if (job == null || job.state != TaskState.COMPLETED || job.deleted) return;
                try {
                    File result = new File(directory(id), "result.bin");
                    if (!result.getCanonicalFile().getParentFile().equals(directory(id).getCanonicalFile())) throw new IOException();
                    context.revokeUriPermission(uri(id), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Files.deleteIfExists(result.toPath());
                    job.deleted = true; job.message = "结果已由用户删除"; save(job);
                } catch (Exception e) { userMessage = "删除结果未完成，请稍后重试。"; }
            }
        });
    }
    synchronized void stopForTimeout() { stopServiceWork("系统后台处理时间已到，任务已停止。"); }
    synchronized void stopForServiceEnd() { stopServiceWork("系统已结束转换服务，任务已停止。"); }
    private void stopServiceWork(String reason) {
        for (Job job : jobs.values()) if (!job.state.terminal()) {
            if (job.control.stopReason == null) job.control.stopReason = reason;
            job.control.cancel.set(true);
        }
    }
    synchronized void rejectServiceStart(String id) {
        Job job = jobs.get(id);
        if (job != null && !job.state.terminal() && !job.launched) {
            job.launched = true;
            io.execute(() -> finish(job, TaskState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE,
                    "系统未允许启动转换服务，请保持应用可见后重新发起。"));
        }
    }
    synchronized boolean hasActive() {
        for (Job job : jobs.values()) if (!job.state.terminal()) return true;
        return false;
    }
    void setIdleListener(Runnable listener) { idleListener = listener; }
    synchronized void execute(String id) {
        Job job = jobs.get(id);
        if (job == null || job.state.terminal() || job.launched) { signalIdle(); return; }
        job.launched = true; io.execute(() -> run(job));
    }
    private void run(Job job) {
        try {
            job.control.check();
            progress(job, 1, "正在复制媒体文件");
            File dir = directory(job.id); if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
            if (publishedBytes() >= VideoConvertPolicy.MAX_OUTPUTS) throw new VideoConvertEngine.Failure("已保存输出达到 1 GiB 上限，请先保存并删除不再需要的结果。");
            File input = new File(dir, "input.bin");
            long copied = 0;
            try (InputStream in = context.getContentResolver().openInputStream(Uri.parse(job.input)); FileOutputStream out = new FileOutputStream(input)) {
                if (in == null) throw new IOException();
                byte[] buffer = new byte[128 * 1024]; int n;
                while ((n = in.read(buffer)) != -1) {
                    job.control.check(); copied += n;
                    if (copied > VideoConvertPolicy.MAX_INPUT) throw new VideoConvertEngine.Failure("输入超过 512 MiB 暂存上限。");
                    if (dir.getUsableSpace() < VideoConvertPolicy.RESERVE + n) throw new VideoConvertEngine.Failure("可用空间不足，未开始转换。");
                    out.write(buffer, 0, n);
                }
                out.getFD().sync();
            }
            if (copied == 0) throw new VideoConvertEngine.Failure("输入媒体文件为空。");
            ModuleRuntime.loadVideoLibrary("ffmpegkit");
            File partial = new File(dir, "output.partial");
            VideoConvertEngine.convert(input, partial, job.format, job.audioOnly, job.control,
                    p -> progress(job, p, p >= 88 ? "正在核对输出文件" : "正在转换媒体文件"));
            job.control.check();
            if (publishedBytes() + partial.length() > VideoConvertPolicy.MAX_OUTPUTS)
                throw new VideoConvertEngine.Failure("已保存输出将超过 1 GiB 上限，未发布临时文件。");
            synchronized (this) {
                job.control.check();
                Files.move(partial.toPath(), new File(dir, "result.bin").toPath(), StandardCopyOption.ATOMIC_MOVE);
                // Persist before exposing COMPLETED to status/provider. No replace-existing flag.
                job.state = TaskState.COMPLETED; job.progress = 100; job.message = "转换完成";
                try { save(job); }
                catch (Exception failure) { job.state = TaskState.RUNNING; throw failure; }
            }
            finish(job, TaskState.COMPLETED, ErrorCode.OK, "转换完成");
        } catch (CancellationException e) {
            if (job.control.stopReason != null) finish(job, TaskState.FAILED, ErrorCode.TASK_FAILED, job.control.stopReason);
            else finish(job, TaskState.CANCELLED, ErrorCode.OK, "转换已取消");
        } catch (VideoConvertEngine.Failure e) { finish(job, TaskState.FAILED, ErrorCode.TASK_FAILED, e.safe); }
        catch (Error e) {
            // The patched FFmpeg NativeLoader wraps missing library failures in plain Error.
            finish(job, TaskState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, "视频引擎无法载入或执行，请检查已安装模块并重新打开应用。");
            if (e instanceof VirtualMachineError || e instanceof ThreadDeath) throw e;
        }
        catch (Exception e) { finish(job, TaskState.FAILED, ErrorCode.TASK_FAILED, "转换未完成，请检查文件完整性、授权与剩余空间。"); }
    }
    private synchronized void progress(Job job, int percent, String text) {
        if (job.state.terminal()) return;
        job.state = TaskState.RUNNING; job.progress = Math.max(job.progress, Math.min(95, percent));
        if (!job.control.cancel.get()) job.message = text;
        // Transient progress is polled from memory; initial admission and all terminal states are durable.
    }
    private void finish(Job job, TaskState state, ErrorCode error, String text) {
        synchronized (this) {
            job.state = state; job.error = error.name(); job.progress = state == TaskState.COMPLETED ? 100 : -1; job.message = text;
            try { save(job); }
            catch (Exception e) {
                // Never expose a successful file if the commit record could not be saved.
                if (state != TaskState.COMPLETED || !committed(job)) {
                    job.state = TaskState.FAILED; job.error = ErrorCode.TASK_FAILED.name(); job.progress = -1;
                    job.message = "任务停止，但记录保存失败；未发布输出。";
                }
            }
            cleanup(job);
            // This method runs only after native callbacks have joined or before native launch.
            if (job.biliLease != null) { job.biliLease.close(); job.biliLease = null; }
            if (job.videoLease != null) { job.videoLease.close(); job.videoLease = null; }
        }
        notifyHost(job); signalIdle();
    }
    private synchronized boolean committed(Job job) {
        try { return read(new File(directory(job.id), "record.json")).state == TaskState.COMPLETED; }
        catch (Exception e) { return false; }
    }
    private void notifyHost(Job job) {
        UpdateSink callback = sink;
        if (callback != null) try { callback.recordUpdate(job.id, status(job.id)); } catch (RuntimeException ignored) { /* replay on next configure */ }
    }
    private void signalIdle() { main.post(() -> { Runnable listener = idleListener; if (listener != null && !hasActive()) listener.run(); }); }
    private TaskUpdate update(Job job) {
        Map<String,String> result = null;
        if (job.state == TaskState.COMPLETED) result = Map.of("uri", uri(job.id).toString(),
                "mimeType", VideoConvertPolicy.mime(job.format, job.audioOnly), "fileName", "转换结果." + job.format);
        return new TaskUpdate(job.state, job.progress, ErrorCode.valueOf(job.error), job.message, job.id, result);
    }
    private Uri uri(String id) { return Uri.parse("content://" + context.getPackageName() + ".video.outputs/" + id); }
    private File directory(String id) throws IOException {
        if (!VideoConvertPolicy.validId(id)) throw new IOException();
        File dir = new File(root, id);
        if (!dir.getCanonicalFile().getParentFile().equals(root.getCanonicalFile())) throw new IOException();
        return dir;
    }
    synchronized File output(String id) throws FileNotFoundException {
        Job job = jobs.get(id);
        try {
            if (!ready || job == null || job.state != TaskState.COMPLETED || job.deleted) throw new IOException();
            File dir = directory(id), file = new File(dir, "result.bin");
            if (!file.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile()) || !file.isFile()) throw new IOException();
            return file;
        } catch (IOException e) { throw new FileNotFoundException("转换结果不可用"); }
    }
    synchronized Item item(String id) { Job job = jobs.get(id); return job == null ? null : new Item(job, this); }
    void awaitRecovery() throws FileNotFoundException {
        try {
            if (!recovered.await(5, TimeUnit.SECONDS) || !ready) throw new FileNotFoundException("转换记录尚未恢复");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new FileNotFoundException("转换记录尚未恢复"); }
    }
    private long publishedBytes() throws IOException {
        long bytes = 0;
        for (Job job : snapshotJobs()) if (job.state == TaskState.COMPLETED) bytes += new File(directory(job.id), "result.bin").length();
        return bytes;
    }
    private void save(Job job) throws IOException, JSONException {
        File dir = directory(job.id); if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        JSONObject json = new JSONObject().put("id", job.id).put("input", job.input).put("format", job.format)
                .put("audioOnly", job.audioOnly).put("deleted", job.deleted).put("created", job.created).put("state", job.state.name())
                .put("progress", job.progress).put("message", job.message).put("error", job.error);
        AtomicFile atomic = new AtomicFile(new File(dir, "record.json")); FileOutputStream out = null;
        byte[] expected = json.toString().getBytes(StandardCharsets.UTF_8);
        try {
            out = atomic.startWrite(); out.write(expected); out.getFD().sync(); atomic.finishWrite(out); out = null;
            // AtomicFile.finishWrite logs some rename failures instead of throwing. Verify admission
            // and commit bytes before starting native work or exposing a completed output.
            try (InputStream check = atomic.openRead()) {
                for (byte value : expected) if (check.read() != (value & 255)) throw new IOException();
                if (check.read() != -1) throw new IOException();
            }
        }
        catch (IOException e) { atomic.failWrite(out); throw e; }
    }
    private Job read(File record) throws Exception {
        byte[] bytes;
        try (InputStream in = new AtomicFile(record).openRead(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096]; int count;
            while ((count = in.read(chunk)) != -1) {
                if (buffer.size() + count > 16 * 1024) throw new IOException();
                buffer.write(chunk, 0, count);
            }
            bytes = buffer.toByteArray();
        }
        if (bytes.length > 16 * 1024) throw new IOException();
        JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        String id = json.getString("id"), input = json.getString("input"), format = json.getString("format");
        VideoConvertPolicy.checkInput(id, input, context.getPackageName() + ".ecosystem.inputs");
        VideoConvertPolicy.format(Map.of("outputFormat", format));
        if (!record.getParentFile().getName().equals(id)) throw new IOException();
        Job job = new Job(id, input, format, json.getBoolean("audioOnly"), json.getLong("created"));
        job.deleted = json.optBoolean("deleted", false);
        job.state = TaskState.valueOf(json.getString("state")); job.progress = json.getInt("progress");
        job.message = json.getString("message"); job.error = ErrorCode.valueOf(json.getString("error")).name();
        update(job); return job;
    }
    private void restore() {
        try {
            if (!root.isDirectory() && !root.mkdirs()) return;
            File[] dirs = root.listFiles(); if (dirs == null) return;
            for (File dir : dirs) {
                if (!VideoConvertPolicy.validId(dir.getName()) || !dir.isDirectory()) continue;
                Job job;
                try { job = read(new File(directory(dir.getName()), "record.json")); }
                catch (Exception e) {
                    // Preserve admission UUID even after a corrupt record; never replay start over its files.
                    String id = dir.getName();
                    job = new Job(id, "content://" + context.getPackageName() + ".ecosystem.inputs/" + id, "mp4", false, 0);
                    job.state = TaskState.FAILED; job.error = ErrorCode.TASK_FAILED.name(); job.message = "转换记录损坏，未自动重试。";
                }
                synchronized (this) { jobs.put(job.id, job); }
                if (!job.state.terminal()) {
                    job.state = TaskState.FAILED; job.error = ErrorCode.TASK_FAILED.name(); job.progress = -1;
                    job.message = "上次转换被系统中断，未自动重试；请重新发起任务。";
                }
                if (job.state == TaskState.COMPLETED && !new File(dir, "result.bin").isFile()) {
                    job.deleted = true; job.message = "已完成输出已删除或不可用";
                }
                try { save(job); } catch (Exception ignored) { }
                cleanup(job);
            }
            ready = true;
            for (Job job : snapshotJobs()) notifyHost(job);
        } catch (Exception ignored) { ready = false; }
        finally { recovered.countDown(); }
    }
    private void cleanup(Job job) {
        try {
            File dir = directory(job.id);
            for (String name : List.of("input.bin", "output.partial", "result.bin")) {
                if (name.equals("result.bin") && job.state == TaskState.COMPLETED) continue;
                File file = new File(dir, name);
                if (file.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile())) Files.deleteIfExists(file.toPath());
            }
        } catch (IOException ignored) { /* no recursive deletion; next process restore retries */ }
    }
}
