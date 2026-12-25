package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import cn.jianapp.ModuleLifecycleGate;
import cn.jianapp.ModuleRuntime;
import cn.jianapp.contract.*;
import java.util.*;
import java.util.concurrent.*;

/** Short metadata transactions; provider I/O never runs under the transaction lock. */
public final class CapabilityCenter {
    public interface Registrar { void register(Activity activity, CapabilityRegistry registry); }
    private static final String STAGING = "host:staging:v1";
    private static final String HANDOFF = "host:handoff:v1";
    private static final String RELEASED = "host:released:v1";
    private static CapabilityCenter instance;
    private static final ExecutorService UPDATES = Executors.newSingleThreadExecutor();
    private static final ExecutorService CLEANUP = Executors.newSingleThreadExecutor();
    private static final ThreadPoolExecutor COPIES = new ThreadPoolExecutor(2, 2, 30,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(16), new ThreadPoolExecutor.AbortPolicy());
    private static final ScheduledExecutorService TIMEOUTS = Executors.newSingleThreadScheduledExecutor();
    private final Object transaction = new Object();
    private final Context application;
    private volatile Registrar registrar = (activity, registry) -> {};
    private volatile PersistentTaskStore store;
    private volatile TaskInputStore inputs;
    private volatile boolean ready;
    private final Map<String, ModuleLifecycleGate.Lease> leases = new HashMap<>();
    private final Map<String, Preparation> preparations = new HashMap<>();
    private final Set<String> pendingRelease = new HashSet<>();

    private static final class Preparation {
        final PreparationState state = new PreparationState();
        final TaskInputStore.CopyControl control = new TaskInputStore.CopyControl();
        final CompletableFuture<Void> settled = new CompletableFuture<>();
        final Activity activity;
        final Request request;
        final CapabilityHandler handler;
        Preparation(Activity activity, Request request, CapabilityHandler handler) {
            this.activity = activity; this.request = request; this.handler = handler;
        }
    }

    private CapabilityCenter(Context context) {
        application = context;
        UPDATES.execute(() -> { synchronized (transaction) {
            try { ensureStorage(); } catch (RuntimeException unavailable) { /* Fail closed. */ }
        }});
    }

    public static synchronized CapabilityCenter get(Context context) {
        if (instance == null) instance = new CapabilityCenter(context.getApplicationContext());
        return instance;
    }
    public void setRegistrar(Registrar value) { registrar = Objects.requireNonNull(value); }
    public boolean isLifecycleReady() { return ready; }

    private void ensureStorage() {
        if (ready) return;
        if (store == null) {
            TaskInputStore staged = new TaskInputStore(application);
            PersistentTaskStore loaded = new PersistentTaskStore(application);
            Set<String> known = new HashSet<>();
            for (TaskSnapshot task : loaded.all()) known.add(task.taskId);
            Set<String> interrupted;
            try { interrupted = staged.recoverInterrupted(known, taskId -> {
                TaskSnapshot task = loaded.get(taskId);
                if (task != null && !task.state.terminal()) loaded.save(task.update(
                        TaskUpdate.failed(ErrorCode.TASK_FAILED, "文件准备被上次进程退出中断，请重新选择文件"),
                        System.currentTimeMillis()));
            }); }
            catch (java.io.IOException failure) { throw new IllegalStateException("Input recovery unavailable"); }
            for (TaskSnapshot task : loaded.all()) {
                if (!task.state.terminal() && (STAGING.equals(task.backendTaskId) || interrupted.contains(task.taskId))) {
                    loaded.save(task.update(TaskUpdate.failed(ErrorCode.TASK_FAILED,
                            "文件准备被上次进程退出中断，请重新选择文件"), System.currentTimeMillis()));
                    try { staged.release(task.taskId); } catch (java.io.IOException ignored) {}
                }
            }
            inputs = staged;
            store = loaded;
        }
        for (TaskSnapshot task : store.all()) {
            String module = ModuleRuntime.moduleForCapability(task.capabilityId);
            if (module != null && needsLease(task) && !leases.containsKey(task.taskId)) {
                ModuleLifecycleGate.Lease lease = ModuleRuntime.tryUseModule(module);
                if (lease == null) throw new IllegalStateException("Module recovery busy");
                leases.put(task.taskId, lease);
            }
            releaseIfFinished(task);
        }
        ready = true;
    }

    Response dispatchVerified(Activity activity, CallerIdentity caller, Request request) {
        return dispatchVerified(activity, caller, request, false);
    }

    Response dispatchVerified(Activity activity, CallerIdentity caller, Request request, boolean extendedTools) {
        return dispatchVerified(activity, caller, request, extendedTools, null);
    }
    Response dispatchAutomationResources(Activity activity, AutomationCaller caller, Request request) {
        if (!new AutomationAccess(application).allows(caller, request.capabilityId)) throw new SecurityException();
        return dispatchVerified(activity, caller.taskOwner(), request, true, caller.uriOwner());
    }
    private Response dispatchVerified(Activity activity, CallerIdentity caller, Request request, boolean extendedTools, CallerIdentity resourceCaller) {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Dispatch needs a worker");
        synchronized (transaction) {
            ensureStorage();
            if (caller == null) return Response.error(0, null, ErrorCode.UNAUTHORIZED, "调用方未经验证");
            // Legacy IPC never accepts raw multi-resource URIs. Automation resolves owner-bound references first.
            boolean hostUi = caller.uid == Process.myUid() && application.getPackageName().equals(caller.packageName);
            if (!hostUi && request != null && (Protocol.START.equals(request.method) || Protocol.CANCEL.equals(request.method))
                    && !cn.jianapp.MultiAppLinks.enabled(application))
                return Response.error(1, request.requestId, ErrorCode.CAPABILITY_UNAVAILABLE, "多应用联通已关闭");
            if (request != null && request.resources != null && !(hostUi ? UriAccessPolicy.mayUseResources(application, request.resources)
                    : resourceCaller != null && UriAccessPolicy.callerMayUseResources(application, resourceCaller, request.resources))) {
                return Response.error(1, request.requestId, ErrorCode.URI_PERMISSION_DENIED, "文件或目标目录授权不可用");
            }
            CapabilityRegistry registry = new CapabilityRegistry();
            String module = request == null ? null : ModuleRuntime.moduleForCapability(request.capabilityId);
            ModuleLifecycleGate.Lease admission = request != null && Protocol.START.equals(request.method)
                    && module != null ? ModuleRuntime.tryUseModule(module) : null;
            final ModuleLifecycleGate.Lease[] transferable = {admission};
            try {
                registrar.register(activity, registry);
                CapabilityRegistry guarded = new CapabilityRegistry();
                for (Capability original : registry.list()) {
                    // V1 serializes no schema; old clients can validate only its original standard operations.
                    if (!extendedTools && StandardCapabilities.find(original.id) == null) continue;
                    if (!hostUi && original.specification != null && original.specification.resources != null
                            && !(extendedTools && original.specification.resources.automationReferences)) continue;
                    CapabilityHandler backend = registry.get(original.id).handler;
                    boolean busy = request != null && Protocol.START.equals(request.method)
                            && original.id.equals(request.capabilityId) && module != null && admission == null;
                    Capability capability = busy ? original.withState(false,
                            "模块正在更新或删除", original.supportsCancellation) : original;
                    if (request != null && preparations.containsKey(request.taskId) && !capability.supportsCancellation) {
                        capability = capability.withState(capability.available, capability.unavailableReason, true);
                    }
                    guarded.register(capability, new CapabilityHandler() {
                        public TaskUpdate start(String taskId, Request input) throws Exception {
                            if (transferable[0] != null) { leases.put(taskId, transferable[0]); transferable[0] = null; }
                            if (input.resources == null && input.input != null && input.input.startsWith("content:")) {
                                Preparation work = new Preparation(activity, input, backend);
                                TaskSnapshot accepted = store.get(taskId);
                                store.save(accepted.update(new TaskUpdate(TaskState.ACCEPTED, -1, ErrorCode.OK,
                                        "正在准备文件", STAGING, null), System.currentTimeMillis()));
                                preparations.put(taskId, work);
                                try {
                                    COPIES.execute(() -> prepare(taskId, work));
                                    TIMEOUTS.schedule(() -> timeoutPreparation(taskId, work), 60, TimeUnit.SECONDS);
                                } catch (RejectedExecutionException full) {
                                    work.control.cancel(); work.state.cancel(); preparations.remove(taskId);
                                    return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "文件准备队列已满，请稍后重试");
                                }
                                return new TaskUpdate(TaskState.ACCEPTED, -1, ErrorCode.OK, "正在准备文件", STAGING, null);
                            }
                            return validateOutput(onMain(() -> backend.start(taskId, input)));
                        }
                        public TaskUpdate status(TaskSnapshot previous) throws Exception {
                            Preparation work = preparations.get(previous.taskId);
                            if (work != null) return unchanged(previous);
                            return validateOutput(onMain(() -> backend.status(previous)));
                        }
                        public TaskUpdate cancel(TaskSnapshot previous) throws Exception {
                            Preparation work = preparations.get(previous.taskId);
                            if (work != null) {
                                if (work.state.phase() == PreparationState.Phase.COPYING) {
                                    work.control.cancel(); work.state.cancel();
                                    return TaskUpdate.cancelled();
                                }
                                throw new UnsupportedOperationException("Handoff cancellation not accepted");
                            }
                            return validateOutput(onMain(() -> backend.cancel(previous)));
                        }
                    });
                }
                Response response = new CapabilityDispatcher(guarded, store).dispatch(caller, request);
                if (response.task != null) releaseIfFinished(store.get(response.task.taskId));
                return response;
            } finally { if (transferable[0] != null) transferable[0].close(); }
        }
    }

    private void prepare(String taskId, Preparation work) {
        try {
            Request prepared = inputs.prepare(taskId, work.request, work.control);
            synchronized (transaction) {
                TaskSnapshot task = store.get(taskId);
                if (task.state.terminal() || work.state.phase() != PreparationState.Phase.COPYING) return;
                store.save(task.update(new TaskUpdate(TaskState.ACCEPTED, -1, ErrorCode.OK,
                        "正在交接文件", HANDOFF, null), System.currentTimeMillis()));
                if (!work.state.beginHandoff()) return;
            }
            TaskUpdate result = validateOutput(onMain(() -> work.handler.start(taskId, prepared)));
            synchronized (transaction) { saveBackendUpdate(taskId, result); }
        } catch (Exception failure) {
            synchronized (transaction) {
                if (work.state.phase() == PreparationState.Phase.COPYING) {
                    ErrorCode code = failure instanceof SecurityException ? ErrorCode.URI_PERMISSION_DENIED
                            : failure instanceof TaskInputStore.InputLimitException ? ErrorCode.INVALID_INPUT : ErrorCode.TASK_FAILED;
                    String message = failure instanceof TaskInputStore.InputLimitException
                            ? "文件超过 512 MiB 或暂存总量超过 1 GiB" : "文件准备失败，请检查授权和存储空间";
                    saveBackendUpdate(taskId, TaskUpdate.failed(code, message));
                }
            }
        } finally {
            try {
                synchronized (transaction) {
                    releaseIfFinished(store.get(taskId));
                }
            } finally {
                work.state.finish();
                CLEANUP.execute(() -> {
                    try {
                        TaskSnapshot task = store.get(taskId);
                        if (task != null && (task.state == TaskState.FAILED || task.state == TaskState.CANCELLED)) inputs.release(taskId);
                    } catch (java.io.IOException ignored) {
                        // Retain evidence on deletion failure; never broaden the target directory.
                    } finally {
                        synchronized (transaction) { preparations.remove(taskId, work); }
                        work.settled.complete(null);
                    }
                });
            }
        }
    }

    private void timeoutPreparation(String taskId, Preparation work) {
        synchronized (transaction) {
            if (preparations.get(taskId) != work || work.state.phase() != PreparationState.Phase.COPYING) return;
            work.control.cancel();
            try { saveBackendUpdate(taskId, TaskUpdate.failed(ErrorCode.TASK_FAILED, "文件准备超过 60 秒，已停止交接")); }
            finally { work.state.cancel(); }
        }
    }

    /** Keep initial gateway alive for its grant; no request worker waits on provider I/O. */
    boolean afterPreparation(Activity activity, Response response, Runnable deliver) {
        synchronized (transaction) {
            Preparation work = response.task == null ? null : preparations.get(response.task.taskId);
            if (work == null || work.activity != activity) return false;
            work.settled.thenRunAsync(deliver);
            return true;
        }
    }

    Response latest(Response response) {
        synchronized (transaction) {
            if (response.task == null) return response;
            TaskSnapshot task = store.get(response.task.taskId);
            return new Response(response.protocolVersion, response.requestId, response.errorCode,
                    response.message, response.capabilities, task);
        }
    }

    public Response dispatchFromHostUi(Activity activity, Request request) {
        return dispatchVerified(activity, new CallerIdentity(activity.getPackageName(), Process.myUid()), request, true);
    }

    /** Internal discovery for host automation UI; no new exported endpoint or caller privileges. */
    public List<Map<String, Object>> describeToolsFromHostUi(Activity activity) {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Discovery needs a worker");
        synchronized (transaction) {
            ensureStorage();
            CapabilityRegistry registry = new CapabilityRegistry();
            registrar.register(activity, registry);
            return CapabilityTools.describe(registry.list());
        }
    }

    Response enqueueConfirmedDownload(AutomationCaller caller, String id, Map<String, Object> args) {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Dispatch needs a worker");
        Capability capability = cn.jianapp.downloader.DownloadModule.publicAttachment();
        final Request request;
        try { request = CapabilityTools.startRequest(capability, id, args); }
        catch (IllegalArgumentException invalid) { return Response.error(1, id, ErrorCode.INVALID_INPUT, "公开附件参数无效"); }
        synchronized (transaction) {
            if (!cn.jianapp.MultiAppLinks.enabled(application))
                return Response.error(1, id, ErrorCode.CAPABILITY_UNAVAILABLE, "多应用联通已关闭");
            ensureStorage();
            CapabilityRegistry registry = new CapabilityRegistry();
            cn.jianapp.downloader.DownloadCapabilityHandler handler = new cn.jianapp.downloader.DownloadCapabilityHandler(application, true);
            registry.register(capability, handler);
            Response response = new CapabilityDispatcher(registry, store).dispatch(caller.taskOwner(), request);
            TaskSnapshot task = response.task;
            if (response.errorCode == ErrorCode.OK && task != null && task.state == TaskState.ACCEPTED && task.backendTaskId == null) {
                // An exact replay can repair a process death between ledger admission and queue persistence.
                // The downloader itself deduplicates on this durable task ID.
                saveBackendUpdate(task.taskId, validateOutput(handler.start(task.taskId, request)));
                return new Response(1, id, ErrorCode.OK, "", null, store.get(task.taskId));
            }
            return response;
        }
    }

    /** Read only a completed result owned by the separately authenticated automation principal. */
    Response automationSnapshot(CallerIdentity owner, Request request) {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Snapshot needs a worker");
        synchronized (transaction) {
            ensureStorage();
            if (owner == null || request == null || !Protocol.STATUS.equals(request.method)) throw new SecurityException();
            TaskSnapshot task = store.get(request.taskId);
            // Do not disclose whether an ID exists under another owner or capability.
            if (task == null || !owner.equals(task.owner) || !request.capabilityId.equals(task.capabilityId))
                return Response.error(1, request.requestId, ErrorCode.TASK_NOT_FOUND, "任务不存在或不属于当前调用方");
            if (Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(task.capabilityId) && !task.state.terminal()) {
                TaskUpdate latest = cn.jianapp.downloader.DownloadCapabilityHandler.durableBackgroundResult(application, task.taskId);
                if (latest != null) {
                    saveBackendUpdate(task.taskId, validateOutput(latest));
                    task = store.get(task.taskId);
                }
            }
            return new Response(1, request.requestId, ErrorCode.OK, "", null, task);
        }
    }

    /** Read only a completed result owned by the separately authenticated automation principal. */
    String automationOutput(CallerIdentity owner, String taskId, String capabilityId) {
        synchronized (transaction) {
            ensureStorage();
            TaskSnapshot task = store.get(taskId);
            if (task == null || !owner.equals(task.owner) || !capabilityId.equals(task.capabilityId)
                    || task.state != TaskState.COMPLETED || !RequestValidator.validResult(task.result)) {
                throw new SecurityException("Output is not owned by caller");
            }
            String uri = task.result.get("uri");
            if (uri == null) throw new SecurityException("No completed file result");
            return uri;
        }
    }

    public boolean hasActiveTasks(String capabilityId) {
        PersistentTaskStore current = store;
        if (!ready || current == null) return true;
        for (TaskSnapshot task : current.all()) if (task.capabilityId.equals(capabilityId) && needsLease(task)) return true;
        return false;
    }

    public void releaseInput(String taskId) { UPDATES.execute(() -> { synchronized (transaction) {
        try {
            ensureStorage();
            TaskSnapshot task = store.get(taskId);
            if (task == null || !task.retainsInputUntilConsumerRelease) return;
            pendingRelease.add(taskId);
            releaseIfFinished(task);
        } catch (RuntimeException unavailable) { /* Retain if state cannot be confirmed. */ }
    }}); }

    public void recordUpdate(String taskId, TaskUpdate update) { UPDATES.execute(() -> { synchronized (transaction) {
        try { ensureStorage(); saveBackendUpdate(taskId, validateOutput(update)); }
        catch (RuntimeException unavailable) { /* status retries backend recovery. */ }
    }}); }

    public boolean recordDurableDownloadUpdate(String taskId, TaskUpdate update) {
        if (Looper.myLooper() == Looper.getMainLooper()) return false;
        synchronized (transaction) {
            ensureStorage();
            TaskSnapshot task = store.get(taskId);
            if (task == null || !Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(task.capabilityId) || !update.state.terminal()) return false;
            saveBackendUpdate(taskId, validateOutput(update));
            return store.get(taskId).state.terminal();
        }
    }

    private void saveBackendUpdate(String taskId, TaskUpdate update) {
        TaskSnapshot task = store.get(taskId);
        if (task == null || task.state.terminal()) return;
        store.save(task.update(update, System.currentTimeMillis()));
        releaseIfFinished(store.get(taskId));
    }

    private void releaseIfFinished(TaskSnapshot task) {
        if (task == null) return;
        boolean release = task.state == TaskState.FAILED || task.state == TaskState.CANCELLED
                || (task.state == TaskState.COMPLETED && (!task.retainsInputUntilConsumerRelease
                || pendingRelease.contains(task.taskId) || RELEASED.equals(task.backendTaskId)));
        if (!release) return;
        if (task.state == TaskState.COMPLETED && task.retainsInputUntilConsumerRelease && !RELEASED.equals(task.backendTaskId)) {
            store.save(task.update(new TaskUpdate(task.state, task.progress, task.errorCode,
                    task.message, RELEASED, task.result), System.currentTimeMillis()));
        }
        pendingRelease.remove(task.taskId);
        ModuleLifecycleGate.Lease lease = leases.remove(task.taskId);
        if (lease != null) lease.close();
        CLEANUP.execute(() -> { try { inputs.release(task.taskId); } catch (java.io.IOException | IllegalArgumentException ignored) {} });
    }

    private static boolean needsLease(TaskSnapshot task) {
        return !task.state.terminal() || (task.state == TaskState.COMPLETED && task.retainsInputUntilConsumerRelease
                && !RELEASED.equals(task.backendTaskId));
    }
    private static TaskUpdate unchanged(TaskSnapshot task) {
        return new TaskUpdate(task.state, task.progress, task.errorCode, task.message, task.backendTaskId, task.result);
    }
    private static TaskUpdate validateOutput(TaskUpdate update) {
        if (update == null || !RequestValidator.validResult(update.result) || update.message.length() > 256
                || (update.backendTaskId != null && (update.backendTaskId.length() > 256 || update.backendTaskId.startsWith("host:")))) {
            throw new IllegalArgumentException("Invalid backend update");
        }
        String uri = update.result.get("uri");
        if (uri != null && TaskInputStore.AUTHORITY.equals(android.net.Uri.parse(uri).getAuthority())) {
            throw new IllegalArgumentException("Staged inputs cannot become outputs");
        }
        return update;
    }
    private static <T> T onMain(Callable<T> action) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return action.call();
        FutureTask<T> task = new FutureTask<>(action);
        new Handler(Looper.getMainLooper()).post(task);
        try { return task.get(); }
        catch (ExecutionException failure) {
            if (failure.getCause() instanceof Exception) throw (Exception) failure.getCause();
            throw new IllegalStateException("Handler failed");
        }
    }
}
