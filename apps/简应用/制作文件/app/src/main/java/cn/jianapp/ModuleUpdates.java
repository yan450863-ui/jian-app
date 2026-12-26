// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** One in-process check shared between the home screen and module manager. */
final class ModuleUpdates {
    interface Pending extends AutoCloseable {
        String message();
        void install() throws Exception;
        @Override void close();
    }

    interface Offer {
        String title();
        String details();
        Pending download(Context c) throws Exception;
    }

    record Official(ModuleUpdater.Available item) implements Offer {
        public String title() { return ModuleRegistry.title(item.release().id); }
        public String details() {
            return "官方模块 · v" + item.installed() + " → v" + item.release().version;
        }
        public Pending download(Context c) throws Exception { return ModuleUpdater.download(c, item); }
    }

    record Personal(MiniStore.Record current, AuthorSource source, AuthorSource.Release release) implements Offer {
        public String title() { return current.info.name; }
        public String details() {
            return "作者发布 · " + source.host() + "\nv" + current.version + " → v" + release.version();
        }
        public Pending download(Context c) throws Exception {
            MiniPackage program = source.download(c, current, release);
            return new Pending() {
                public String message() {
                    return "已核对作者签名和文件摘要。\n" + source.host() + "\n" + program.info.id
                            + "\n新版名称：" + program.info.name
                            + (program.info.capabilities.contains("storage") ? "\n可读写本小应用的本地数据。" : "")
                            + "\n保留原数据，可在菜单中恢复上一版。";
                }
                public void install() throws Exception {
                    synchronized (PersonalModuleStore.LOCK) {
                        synchronized (MiniStore.LOCK) {
                            MiniPackage.valid(source.enabled(c, current.info.id), "订阅已取消。");
                            new MiniStore(c).importShare(program, current);
                        }
                    }
                }
                public void close() { program.close(); }
            };
        }
    }

    record Report(List<Offer> offers, List<String> failed, int sources) {
        String summary() {
            if (sources == 0 && failed.isEmpty()) return "暂无可检查的模块。可在个人模块菜单中订阅作者更新。";
            if (!failed.isEmpty()) return "未能检查：" + String.join("、", failed) + "。请稍后重试。";
            return offers.isEmpty() ? "已检查的模块均无新版" : offers.size() + " 个模块可更新";
        }
    }

    private static final ExecutorService queue = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final AtomicLong generation = new AtomicLong();
    private static final List<Consumer<Report>> waiting = new ArrayList<>();
    private static long cachedGeneration = -1, expires;
    private static Report cached;

    static long revision() { return generation.get(); }
    static void invalidate() { generation.incrementAndGet(); }

    static void request(Context context, boolean force, Consumer<Report> listener) {
        Context app = context.getApplicationContext();
        if (!waiting.isEmpty()) { waiting.add(listener); return; }
        if (!force && cached != null && cachedGeneration == generation.get() && SystemClock.elapsedRealtime() < expires) {
            listener.accept(cached);
            return;
        }
        waiting.add(listener);
        start(app);
    }

    private static void start(Context app) {
        long stamp = generation.get();
        queue.execute(() -> {
            Report result;
            try { result = check(app); }
            catch (Exception failure) { result = new Report(List.of(), List.of("模块列表"), 0); }
            Report report = result;
            main.post(() -> {
                if (stamp != generation.get()) { start(app); return; }
                cached = report;
                cachedGeneration = stamp;
                expires = SystemClock.elapsedRealtime() + (report.failed.isEmpty() ? 6 * 3600000L : 10 * 60000L);
                var listeners = new ArrayList<>(waiting);
                waiting.clear();
                for (var listener : listeners) listener.accept(report);
            });
        });
    }

    private static Report check(Context app) throws InterruptedException {
        List<Offer> found = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<Callable<List<Offer>>> jobs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String id : ModuleDataStore.IDS) {
            if (!ModuleDataStore.installed(app, id)) continue;
            names.add("官方模块");
            jobs.add(() -> {
                List<Offer> offers = new ArrayList<>();
                for (var update : ModuleUpdater.check(app)) offers.add(new Official(update));
                return offers;
            });
            break;
        }
        try {
            for (var current : new MiniStore(app).list()) {
                AuthorSource source = AuthorSource.from(current);
                if (source == null || !source.enabled(app, current.info.id)) continue;
                names.add(current.info.name);
                jobs.add(() -> {
                    var next = source.fetch(app, current);
                    return next == null ? List.of() : List.of(new Personal(current, source, next));
                });
            }
        } catch (Exception unavailable) { failed.add("个人模块目录"); }

        if (!jobs.isEmpty()) {
            ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, jobs.size()));
            try {
                var results = pool.invokeAll(jobs, 18, TimeUnit.SECONDS);
                for (int i = 0; i < results.size(); i++) {
                    try { found.addAll(results.get(i).get()); }
                    catch (CancellationException | ExecutionException failure) { failed.add(names.get(i)); }
                }
            } finally { pool.shutdownNow(); }
        }
        return new Report(found, failed, jobs.size());
    }
}
