package cn.jianapp;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Retained, Activity-free task owner. Each install remains ModuleDataStore's atomic operation. */
final class ModuleBatchSession {
    enum Stage { IDLE, SCANNING, READY, INSTALLING, RESULT, REMOVING }
    interface Listener { void changed(); }
    private final Context context;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile WeakReference<Listener> listener = new WeakReference<>(null);
    private volatile boolean disposed, stopRequested;
    private ModuleFolderScanner.Cancellation cancellation;
    private File cache;
    volatile Stage stage = Stage.IDLE;
    volatile String message = "选择文件夹可一次识别多个 ZIP，也支持单个功能包或合集。";
    volatile ModuleFolderScanner.Result result;
    volatile int revision;

    ModuleBatchSession(Context context) { this.context = context.getApplicationContext(); }
    void attach(Listener target) { listener = new WeakReference<>(target); }
    void detach() { listener.clear(); }
    boolean busy() { return stage == Stage.SCANNING || stage == Stage.INSTALLING || stage == Stage.REMOVING; }
    boolean needsRestart() {
        // Query every known ID, including removed modules whose native code is still loaded.
        for (String id : ModuleDataStore.IDS) if (ModuleRuntime.needsRestart(id)) return true;
        return false;
    }
    private void publish() {
        main.post(() -> { Listener value = listener.get(); if (!disposed && value != null) value.changed(); });
    }

    void scan(Uri uri, boolean tree) {
        if (busy() || disposed) return;
        File previous = cache;
        cache = new File(context.getCacheDir(), "module-preview/" + UUID.randomUUID());
        File current = cache;
        result = null;
        cancellation = new ModuleFolderScanner.Cancellation();
        ModuleFolderScanner.Cancellation token = cancellation;
        stage = Stage.SCANNING; message = "正在读取所选" + (tree ? "文件夹…" : "ZIP…");
        publish();
        worker.execute(() -> {
            ModuleDataStore.erase(previous);
            try {
                ModuleFolderScanner.Result found = new ModuleFolderScanner(context, current, token, text -> {
                    message = text; publish();
                }).scan(uri, tree);
                token.checkCancellation();
                refreshRecommendations(found, tree);
                result = found;
                message = "已检查 " + found.files + " 个文件，识别 " + found.entries.size() + " 项";
                if (found.entries.isEmpty()) message += "；未找到可用模块";
                stage = Stage.READY;
            } catch (Exception e) {
                ModuleDataStore.erase(current);
                message = e instanceof ModuleFolderScanner.Cancelled || token.signal.isCanceled()
                        ? "扫描已取消，临时文件已清理" : ModuleFolderScanner.readable(e);
                stage = Stage.IDLE;
            } finally {
                if (disposed) ModuleDataStore.erase(current);
                revision++;
                publish();
            }
        });
    }

    void refreshRecommendations(ModuleFolderScanner.Result found, boolean select) {
        List<ModuleBatchPolicy.Candidate> candidates = new ArrayList<>();
        Map<String, String> installed = new HashMap<>();
        for (ModuleFolderScanner.Entry entry : found.entries) {
            if (entry.local != null) {
                // Local code always needs an explicit selection, including after “全选推荐”.
                entry.recommended = false;
                if (select) entry.selected = false;
                if (entry.succeeded) entry.installedVersion = entry.version;
                candidates.add(new ModuleBatchPolicy.Candidate(entry.id, entry.version, entry.installedVersion, false));
                continue;
            }
            if (!installed.containsKey(entry.id)) installed.put(entry.id,
                    ModuleDataStore.metadata(context, entry.id).optString("version", ""));
            entry.installedVersion = installed.get(entry.id);
            entry.recommended = false;
            if (select) entry.selected = false;
            candidates.add(new ModuleBatchPolicy.Candidate(entry.id, entry.version,
                    entry.installedVersion, entry.selectable()));
        }
        for (int index : ModuleBatchPolicy.recommended(candidates)) {
            ModuleFolderScanner.Entry entry = found.entries.get(index);
            entry.recommended = true;
            if (select) entry.selected = true;
        }
    }

    /** Called only after the visible choices, including same-version/downgrade warnings, are confirmed. */
    void install(List<ModuleFolderScanner.Entry> entries) {
        if (busy() || disposed || entries.isEmpty()) return;
        List<ModuleFolderScanner.Entry> chosen = new ArrayList<>(entries);
        Map<String, String> approvedVersions = new HashMap<>();
        for (ModuleFolderScanner.Entry entry : chosen) {
            if (!entry.selectable() || approvedVersions.containsKey(entry.id)) {
                message = "请为每个模块选择一个可用版本后再确认安装。";
                publish(); return;
            }
            approvedVersions.put(entry.id, entry.installedVersion);
        }
        stopRequested = false;
        stage = Stage.INSTALLING;
        message = "准备安装 " + chosen.size() + " 项…";
        for (ModuleFolderScanner.Entry entry : chosen) {
            entry.failed = false; entry.skipped = false; entry.outcome = "等待安装";
        }
        publish();
        worker.execute(() -> {
            int succeeded = 0, failed = 0, skipped = 0;
            for (int index = 0; index < chosen.size(); index++) {
                ModuleFolderScanner.Entry entry = chosen.get(index);
                if (stopRequested || disposed) {
                    entry.outcome = "已取消，尚未安装"; entry.skipped = true; skipped++;
                    continue;
                }
                message = "正在安装 " + (index + 1) + "/" + chosen.size() + "：" + entry.title + " v" + entry.version;
                entry.outcome = "正在校验与安装…";
                publish();
                try {
                    ModuleBatchLimits.inspect(entry.archive(), () -> {
                        if (stopRequested || disposed) throw new IOException("已取消，尚未安装");
                    });
                    if (entry.local != null) {
                        if (context.getFilesDir().getUsableSpace() < entry.local.length() + ModuleBatchLimits.RESERVE)
                            throw new IOException("存储空间不足，请清理后重试");
                        try (java.io.InputStream input = new java.io.FileInputStream(entry.local);
                             MiniPackage staged = MiniPackage.stage(context, input, entry.digest)) {
                            if (stopRequested || disposed) throw new IOException("已取消，尚未安装");
                            new MiniStore(context).importShare(staged, entry.reviewed);
                        }
                    } else {
                        ModuleDataStore.Pack checked = ModuleDataStore.header(context, entry.pack.archive);
                        if (!entry.id.equals(checked.id) || !entry.version.equals(checked.version))
                            throw new IOException("缓存数据包发生变化，请重新扫描");
                        if (context.getFilesDir().getUsableSpace() < checked.bytes + ModuleBatchLimits.RESERVE)
                            throw new IOException("存储空间不足，需要 " + ((checked.bytes + ModuleBatchLimits.RESERVE + 1048575) / 1048576) + " MB 可用空间");
                        if (stopRequested || disposed) throw new IOException("已取消，尚未安装");
                        ModuleDataStore.installIfCurrent(context, checked, approvedVersions.get(entry.id));
                    }
                    ModuleUpdates.invalidate();
                    entry.succeeded = true; entry.selected = false;
                    entry.outcome = "安装成功"; succeeded++;
                    ModuleDataStore.erase(entry.archive());
                } catch (Exception e) {
                    entry.outcome = ModuleFolderScanner.readable(e);
                    if (stopRequested || disposed) { entry.skipped = true; skipped++; }
                    else { entry.failed = true; failed++; }
                }
                publish();
            }
            refreshRecommendations(result, false);
            message = "本次成功 " + succeeded + " 项，失败 " + failed + " 项"
                    + (skipped > 0 ? "，取消 " + skipped + " 项" : "")
                    + (needsRestart() ? "；模块变更需要重启后完全生效" : "");
            stage = Stage.RESULT;
            revision++;
            if (disposed) ModuleDataStore.erase(cache);
            publish();
        });
    }

    void remove(String id) {
        if (busy() || disposed) return;
        stage = Stage.REMOVING; message = "正在删除资源…"; publish();
        worker.execute(() -> {
            try {
                ModuleDataStore.remove(context, id);
                ModuleUpdates.invalidate();
                message = "数据包已删除，个人资料已保留" + (needsRestart() ? "；模块变更需要重启后完全生效" : "");
            } catch (Exception e) { message = ModuleFolderScanner.readable(e); }
            if (result != null) refreshRecommendations(result, false);
            stage = result == null ? Stage.IDLE : Stage.RESULT;
            if (disposed) ModuleDataStore.erase(cache);
            revision++;
            publish();
        });
    }

    void cancel() {
        if (stage == Stage.SCANNING && cancellation != null) {
            cancellation.cancel(); message = "正在取消扫描并清理临时文件…";
        } else if (stage == Stage.INSTALLING) {
            stopRequested = true; message = "当前模块完成后停止；已成功的模块会保留。";
        }
        publish();
    }

    void clear() {
        if (busy() || disposed) return;
        File previous = cache; cache = null; result = null;
        stage = Stage.IDLE; message = "已清理本次扫描；可重新选择文件夹或 ZIP。";
        worker.execute(() -> ModuleDataStore.erase(previous));
        revision++; publish();
    }

    void dispose() {
        if (disposed) return;
        disposed = true; detach(); cancel();
        // Runs after the active task; never deletes a ZIP while install is reading it.
        worker.execute(() -> ModuleDataStore.erase(cache));
        worker.shutdown();
    }
}
