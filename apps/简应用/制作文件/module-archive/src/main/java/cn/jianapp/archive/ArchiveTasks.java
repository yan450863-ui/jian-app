// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import cn.jianapp.archive.core.ArchiveEngine;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Application-owned serial worker; Activities observe snapshots, never own jobs. */
public final class ArchiveTasks {
    public enum Operation { CREATE, EXTRACT, INSPECT }
    public enum State { QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED }
    public interface Listener { void changed(); }
    public interface UpdateSink { void record(String taskId, cn.jianapp.contract.TaskUpdate update); }
    public interface HostStarter {
        cn.jianapp.contract.Response start(android.app.Activity activity, cn.jianapp.contract.Request request);
    }
    private volatile UpdateSink sink;
    private volatile HostStarter starter;
    private static volatile ArchiveTasks instance;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "archive-tasks"));
    private final ExecutorService canceller = Executors.newSingleThreadExecutor(r -> new Thread(r, "archive-cancel"));
    private final List<Task> tasks = new ArrayList<>();
    private final Set<Listener> listeners = new HashSet<>();
    private final ArchiveTaskStore store;
    private volatile String journalError = "";
    private boolean ready;
    private boolean hostSubmissionPending;

    static final class Task {
        final String id, name;
        final Operation operation;
        final long created;
        boolean centerOwned;
        volatile State state = State.QUEUED;
        volatile String message = "等待开始", outputMime = "application/octet-stream";
        volatile long bytes, total = -1;
        volatile int entries;
        volatile Uri output;
        Uri recoveryTree;
        volatile ArchiveEngine.Catalog catalog;
        Context context;
        ArchiveEngine.Control control;
        final CancellationSignal signal = new CancellationSignal();
        volatile Closeable stream;
        final Set<String> createdChildren = new HashSet<>();
        volatile boolean finishing;
        volatile boolean outputCreateAttempted, writeStarted;
        List<Uri> sources;
        Uri sourceTree, target;
        String outputName;
        ArchiveEngine.Format format;
        char[] password;
        ArchiveTasks owner;
        long lastNotify;
        Task(String id, Operation operation, String name, long created) {
            this.id = id; this.operation = operation; this.name = name; this.created = created;
        }
        boolean active() { return state == State.QUEUED || state == State.RUNNING; }
        void notifyProgress() {
            long now = SystemClock.elapsedRealtime();
            if (now - lastNotify >= 200) { lastNotify = now; owner.publish(); }
        }
    }

    public static final class Snapshot {
        public final String id, name, message, outputMime;
        public final Operation operation;
        public final State state;
        public final long bytes, total, created;
        public final int entries;
        public final Uri output;
        public final ArchiveEngine.Catalog catalog;
        public final boolean centerOwned;
        Snapshot(Task t) {
            id = t.id; name = t.name; message = t.message; outputMime = t.outputMime;
            operation = t.operation; state = t.state; bytes = t.bytes; total = t.total;
            entries = t.entries; created = t.created; output = t.output; catalog = t.catalog;
            centerOwned = t.centerOwned;
        }
        public boolean active() { return state == State.QUEUED || state == State.RUNNING; }
    }

    public static ArchiveTasks get(Context context) {
        if (instance == null) synchronized (ArchiveTasks.class) {
            if (instance == null) instance = new ArchiveTasks(context.getApplicationContext());
        }
        return instance;
    }

    private ArchiveTasks(Context context) {
        this.context = context; store = new ArchiveTaskStore(context);
        worker.execute(() -> {
            try { synchronized (this) { tasks.addAll(store.read()); } }
            catch (IOException error) { journalError = error.getMessage(); }
            cleanAbandonedCaches();
            synchronized (this) { ready = true; }
            publish();
        });
    }

    public synchronized boolean ready() { return ready; }
    public void configure(UpdateSink sink, HostStarter starter) {
        this.sink = java.util.Objects.requireNonNull(sink);
        this.starter = java.util.Objects.requireNonNull(starter);
        publish();
    }
    public boolean hostEntryAvailable() { return ready() && starter != null; }
    public synchronized boolean hostSubmissionPending() { return hostSubmissionPending; }
    public synchronized void beginHostSubmission() {
        if (hostSubmissionPending) throw new IllegalStateException("正在提交归档任务，请稍后。");
        hostSubmissionPending = true;
        publish();
    }
    public void endHostSubmission() {
        synchronized (this) { hostSubmissionPending = false; }
        publish();
    }
    /** UI calls this on a worker. A completed handoff to the task center is not archive completion. */
    public cn.jianapp.contract.Response startFromHost(android.app.Activity activity, cn.jianapp.contract.Request request) {
        HostStarter bridge = starter;
        if (bridge == null) throw new IllegalStateException("归档任务中心尚未就绪");
        return bridge.start(activity, request);
    }
    public String journalError() { return journalError; }
    public synchronized List<Snapshot> list() {
        ArrayList<Snapshot> copy = new ArrayList<>();
        for (Task task : tasks) copy.add(new Snapshot(task));
        return Collections.unmodifiableList(copy);
    }
    public synchronized Snapshot get(String id) {
        for (Task task : tasks) if (task.id.equals(id)) return new Snapshot(task);
        return null;
    }
    public synchronized boolean active() { for (Task task : tasks) if (task.active()) return true; return false; }
    public synchronized void attach(Listener listener) {
        listeners.add(listener);
        main.post(() -> { synchronized (ArchiveTasks.this) { if (!listeners.contains(listener)) return; } listener.changed(); });
    }
    public synchronized void detach(Listener listener) { listeners.remove(listener); }
    private void publish() {
        main.post(() -> {
            List<Listener> copy;
            synchronized (this) { copy = new ArrayList<>(listeners); }
            for (Listener listener : copy) listener.changed();
            UpdateSink current = sink;
            if (current != null) for (Snapshot task : list()) {
                if (task.centerOwned) current.record(task.id, ArchiveCapabilityHandler.update(task));
            }
        });
    }

    /** Foreground user action. Consumes and wipes the supplied password array. */
    public String submit(Operation operation, List<Uri> sources, Uri sourceTree, Uri target, String outputName,
                         ArchiveEngine.Format format, char[] password) {
        return submit(null, operation, sources, sourceTree, target, outputName, format, password);
    }

    /** Only the host capability adapter uses a center UUID already durably accepted by the center. */
    String submitAuthorized(String centerId, Operation operation, List<Uri> sources, Uri sourceTree, Uri target,
                            String outputName, ArchiveEngine.Format format) {
        if (centerId == null || !centerId.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
            throw new IllegalArgumentException("无效任务编号");
        return submit(centerId, operation, sources, sourceTree, target, outputName, format, null);
    }

    private String submit(String centerId, Operation operation, List<Uri> sources, Uri sourceTree, Uri target,
                          String outputName, ArchiveEngine.Format format, char[] password) {
        Task task;
        try {
            synchronized (this) {
                if (!ready) throw new IllegalStateException("正在读取任务记录，请稍后");
                if (centerId != null) {
                    for (Task prior : tasks) if (prior.id.equals(centerId)) {
                        if (!prior.centerOwned || prior.operation != operation) throw new IllegalArgumentException("任务编号冲突");
                        return prior.id;
                    }
                    if (!journalError.isEmpty()) throw new IllegalStateException("任务记录不可用，请检查后重试");
                }
                if (active()) throw new IllegalStateException("请先完成或取消当前任务");
                ArchiveEntry.requireSelection(sources);
                if (operation != Operation.CREATE && sources.size() != 1) throw new IllegalArgumentException("请选择一个压缩包");
                if (operation != Operation.INSPECT) {
                    ArchiveEntry.requireContent(target);
                    if (!android.provider.DocumentsContract.isTreeUri(target))
                        throw new IllegalArgumentException("请先选择目标文件夹");
                }
                if (sourceTree != null) ArchiveEntry.requireContent(sourceTree);
                if (operation == Operation.CREATE && format != ArchiveEngine.Format.ZIP && format != ArchiveEngine.Format.SEVEN_Z)
                    throw new IllegalArgumentException("请选择 ZIP 或 7z");
                if (operation == Operation.CREATE) outputName = archiveName(outputName, format);
                task = new Task(centerId == null ? UUID.randomUUID().toString() : centerId, operation,
                        operation == Operation.CREATE ? "创建归档" : operation == Operation.EXTRACT ? "解压归档" : "查看目录", System.currentTimeMillis());
                task.centerOwned = centerId != null;
                task.owner = this; task.context = context;
                task.sources = new ArrayList<>(sources); task.sourceTree = sourceTree; task.target = target; task.outputName = outputName;
                task.recoveryTree = operation == Operation.INSPECT ? null : target;
                task.format = format; task.password = password == null ? null : password.clone();
                if (operation == Operation.CREATE) {
                    task.outputMime = format == ArchiveEngine.Format.ZIP ? "application/zip" : "application/x-7z-compressed";
                }
                task.control = new ArchiveEngine.Control(new File(context.getCacheDir(), "archive-tasks/" + task.id));
                tasks.add(0, task);
                while (tasks.size() > 24) tasks.remove(tasks.size() - 1);
            }
        } finally { if (password != null) Arrays.fill(password, '\0'); }
        try { context.startForegroundService(new Intent(context, ArchiveService.class)); }
        catch (RuntimeException unavailable) {
            task.state = State.FAILED; task.message = "无法启动后台任务，请保持应用在前台并重试。目标尚未写入。";
            task.output = task.recoveryTree;
            task.outputMime = android.provider.DocumentsContract.Document.MIME_TYPE_DIR;
            wipe(task); worker.execute(this::persist); publish(); return task.id;
        }
        worker.execute(() -> run(task)); publish(); return task.id;
    }

    private void run(Task task) {
        ArchiveSaf saf = new ArchiveSaf(context, task);
        State outcome = State.FAILED;
        try {
            check(task);
            persistOrThrow();
            File workspace = task.control.workspace;
            if (!workspace.mkdirs()) throw new IOException("无法创建任务缓存，请检查可用空间");
            task.state = State.RUNNING; task.message = "读取来源…";
            persistOrThrow(); publish();
            ArchiveEngine.Progress progress = (phase, name, done, total, entries) -> {
                task.message = switch (phase) {
                    case SCANNING -> "检查目录…"; case READING -> "解压中…";
                    case WRITING -> "压缩中…"; case VERIFYING -> "校验中…";
                };
                task.bytes = done; task.total = total; task.entries = entries; task.notifyProgress();
            };
            if (task.operation == Operation.CREATE) {
                List<ArchiveEngine.Source> staged = saf.stage(task.sources, task.sourceTree, new File(workspace, "source"), null);
                File archive = ArchiveEngine.create(staged, new File(workspace, task.format == ArchiveEngine.Format.ZIP ? "output.zip" : "output.7z"),
                        task.format, task.password, task.control, progress);
                check(task); task.message = "保存归档…"; publish();
                task.output = saf.createArchiveTarget(task.target, task.outputName, task.outputMime);
                persistOrThrow();
                saf.commitArchive(archive, task.output, task.target);
            } else {
                File archive = saf.stageArchive(task.sources.get(0), new File(workspace, "source"));
                if (task.operation == Operation.INSPECT) {
                    task.message = "读取目录…"; publish();
                    task.catalog = ArchiveEngine.inspect(archive, task.password, task.control);
                    task.entries = task.catalog.entries.size(); task.total = task.catalog.declaredBytes;
                } else {
                    ArchiveEngine.Extraction extracted = ArchiveEngine.extract(archive, new File(workspace, "output"), task.password, task.control, progress);
                    check(task); task.message = "保存解压文件…"; publish();
                    task.output = saf.createOutputDirectory(task.target);
                    task.outputMime = android.provider.DocumentsContract.Document.MIME_TYPE_DIR;
                    persistOrThrow();
                    saf.commitExtraction(extracted, task.output);
                }
            }
            synchronized (task) { check(task); task.finishing = true; }
            outcome = State.SUCCEEDED;
            task.message = task.operation == Operation.INSPECT ? "目录已读取；未验证全部文件内容。" : "已完成，来源文件保留。";
        } catch (Exception | OutOfMemoryError error) {
            boolean cancelled = task.control.isCancelled();
            synchronized (task) { task.finishing = true; }
            outcome = cancelled ? State.CANCELLED : State.FAILED;
            task.message = cancelled ? "已取消。" : reason(error);
            // A SAF document is user-accessible immediately, even when we just created it.
            // Other processes may have added content. Never delete or recursively roll it back.
            if (task.output == null && task.recoveryTree != null) {
                task.output = task.recoveryTree;
                task.outputMime = android.provider.DocumentsContract.Document.MIME_TYPE_DIR;
            }
            if (task.operation != Operation.INSPECT) task.message += failureOutputNotice(task);
        } finally {
            wipe(task);
            if (!deletePrivate(task.control.workspace, task.control.workspace)) task.message += "部分私有缓存未能清理。";
            task.sources = null; task.sourceTree = null; task.target = null; task.outputName = null; task.stream = null;
            task.state = outcome;
            persist(); publish();
        }
    }

    public void cancel(String id) {
        requestCancel(id);
    }

    /** Returns false if no active worker accepted cancellation, including the final commit window. */
    public boolean requestCancel(String id) {
        Task found = null;
        synchronized (this) {
            for (Task task : tasks) if (task.id.equals(id) && task.active()) { found = task; break; }
        }
        if (found == null || found.control == null) return false;
        Task task = found;
        synchronized (task) {
            if (task.finishing || !task.active()) return false;
            task.control.cancel(); task.message = "正在取消，目标文件将保留…";
        }
        publish();
        canceller.execute(() -> {
            try { task.signal.cancel(); } catch (RuntimeException ignored) { }
            Closeable stream = task.stream;
            try { if (stream != null) stream.close(); } catch (IOException | RuntimeException ignored) { }
        });
        return true;
    }

    public void cancelAll() { for (Snapshot task : list()) if (task.active()) cancel(task.id); }

    public static String archiveName(String value, ArchiveEngine.Format format) {
        String name = value == null ? "" : value.trim();
        String suffix = format == ArchiveEngine.Format.SEVEN_Z ? ".7z" : ".zip";
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(suffix)) name = name.substring(0, name.length() - suffix.length());
        if (name.isEmpty()) name = "归档";
        try { ArchiveSaf.validComponent(name); }
        catch (IOException error) { throw new IllegalArgumentException(error.getMessage()); }
        if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 180)
            throw new IllegalArgumentException("归档名称过长，请缩短名称");
        return name + suffix;
    }

    static String failureOutputNotice(Task task) {
        if (task.writeStarted) return "目标可能已写入部分内容，已保留全部输出；请检查输出位置。";
        if (task.outputCreateAttempted) return "尚未写入文件正文；可能留下空文件或目录，已保留目标供检查。";
        return "尚未创建或写入目标文件。";
    }

    private void persistOrThrow() throws IOException { synchronized (this) { store.write(tasks); } }
    private void persist() {
        try { persistOrThrow(); journalError = ""; }
        catch (IOException error) { journalError = "任务记录未保存；输出仍保留，请记录目标位置。"; }
    }
    private static void check(Task task) throws ArchiveEngine.ArchiveException {
        if (task.control.isCancelled()) throw new ArchiveEngine.ArchiveException(ArchiveEngine.ErrorCode.CANCELLED, "已取消");
    }
    private static void wipe(Task task) { if (task.password != null) { Arrays.fill(task.password, '\0'); task.password = null; } }

    private void cleanAbandonedCaches() {
        // Startup occurs before accepting a new task. Only our UUID task directories are
        // removed; user SAF outputs are never deleted on process recovery.
        File base = new File(context.getCacheDir(), "archive-tasks");
        File[] directories = base.listFiles();
        if (directories == null) return;
        for (File directory : directories) {
            if (!directory.getName().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) continue;
            if (!deletePrivate(base, directory)) journalError = "部分中断任务缓存未清理，请检查可用空间。";
        }
    }
    private static String reason(Throwable error) {
        if (error instanceof ArchiveEngine.ArchiveException archive) return archive.getMessage();
        if (error instanceof SecurityException) return "读取或写入授权失效，请重新选择来源和目标。";
        if (error instanceof OutOfMemoryError) return "可用内存不足，请减少文件数量或选择较小归档。";
        // Provider messages can contain private paths or tokens. Only our adapter's text is exposed.
        if (error instanceof IOException && error.getClass() == IOException.class && error.getStackTrace().length > 0
                && error.getStackTrace()[0].getClassName().startsWith("cn.jianapp.archive.Archive")) return error.getMessage();
        return "处理失败，请检查来源、目标权限和可用空间。";
    }

    private static boolean deletePrivate(File root, File current) {
        try {
            if (!current.exists()) return true;
            if (!current.getCanonicalFile().toPath().startsWith(root.getCanonicalFile().toPath())) return false;
            if (Files.isSymbolicLink(current.toPath())) return current.delete();
            boolean clean = true;
            if (current.isDirectory()) {
                File[] children = current.listFiles();
                if (children == null) return false;
                for (File child : children) clean &= deletePrivate(root, child);
            }
            return current.delete() && clean;
        } catch (IOException | SecurityException failure) { return false; }
    }
}
