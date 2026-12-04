package cn.jianapp;

import android.app.Activity;
import android.app.Application;
import android.content.Context;

import java.util.Arrays;

import cn.jianapp.contract.CapabilityRegistry;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.TaskUpdate;
import cn.jianapp.contract.android.ModuleContribution;
import cn.jianapp.contract.android.ModuleHost;
import cn.jianapp.ecosystem.CapabilityCenter;

/**
 * Host-side capability composition. Each registry is rebuilt per dispatch so
 * ZIP removal and restart requirements become visible without retaining an Activity.
 */
public final class EcosystemModules {
    /** Stable internal handoff key used by ecosystem UI sessions. */
    public static final String TASK_ID = cn.jianapp.contract.android.PersistentHandoffHandler.EXTRA_TASK_ID;

    private static boolean initialized;
    private static final ModuleAssembly MODULES = new ModuleAssembly(Arrays.asList(
            new ConverterModule(), new cn.jianapp.downloader.DownloadModule(), new ViewerModule(),
            new DocumentsModule(), new PlayerModule(),
            new cn.jianapp.archive.ArchiveModule(), new ModulePageContribution("files"),
            new ModuleContribution() {
                private final ApkModule export = new ApkModule();
                public String id() { return "apk"; }
                public void initialize(Context context, ModuleHost host) { export.initialize(context, host); }
                public void register(Activity activity, CapabilityRegistry registry) {
                    new ModulePageContribution("apk").register(activity, registry); export.register(activity, registry);
                }
            }, new ModulePageContribution("bili"), new ModuleContribution() {
                private final PdfModule pdf = new PdfModule();
                public String id() { return "pdf"; }
                public void initialize(Context context, ModuleHost host) { pdf.initialize(context, host); }
                public void register(Activity activity, CapabilityRegistry registry) {
                    new ModulePageContribution("pdf").register(activity, registry); pdf.register(activity, registry);
                }
            }));

    private EcosystemModules() {}

    /**
     * Call once from Application.onCreate after the existing application setup.
     * This method does not retain the Application beyond CapabilityCenter.
     */
    public static synchronized void initialize(Application application) {
        if (initialized) return;
        if (application == null) throw new IllegalArgumentException("Application required");
        CapabilityCenter.get(application).setRegistrar(EcosystemModules::register);
        ModuleRuntime.setTaskStateReady(() -> CapabilityCenter.get(application).isLifecycleReady());
        ModuleHost host = new ModuleHost() {
            public void recordUpdate(String taskId, TaskUpdate update) { CapabilityCenter.get(application).recordUpdate(taskId, update); }
            public boolean recordDurableUpdate(String taskId, TaskUpdate update) { return CapabilityCenter.get(application).recordDurableDownloadUpdate(taskId, update); }
            public cn.jianapp.contract.Response dispatchFromHostUi(Activity activity, Request request) {
                return CapabilityCenter.get(application).dispatchFromHostUi(activity, request);
            }
            public void releaseInput(String taskId) { consumerReleased(application, taskId); }
        };
        new Thread(() -> MODULES.initialize(application, host), "jian-module-initialize").start();
        initialized = true;
    }

    /**
     * Register only adapters backed by real in-process implementations. The
     * registry is temporary and is intentionally rebuilt for every dispatch.
     */
    public static void register(Activity activity, CapabilityRegistry registry) {
        if (activity == null || registry == null) {
            throw new IllegalArgumentException("Activity and registry required");
        }

        MODULES.register(activity, registry);
    }

    /** Existing callback preserved; module-owned journals decide whether handoff completion is known. */
    public static void consumerReleased(Context context, String taskId) {
        if (context == null || !cn.jianapp.contract.android.PersistentHandoffHandler.validTaskId(taskId)) return;
        Context application = context.getApplicationContext();
        if (application == null) application = context;
        ModuleHost direct = directHost(application);
        if (!MODULES.consumerReleased(application, taskId, direct)) direct.releaseInput(taskId);
    }

    /** Replays only durable consumed markers, including modules whose resource pack was removed. */
    public static void recoverConsumerReleases(Application application) {
        if (application != null) MODULES.recoverConsumerReleases(application, directHost(application));
    }

    // Direct center access prevents consumer hooks from recursively calling themselves.
    private static ModuleHost directHost(Context application) {
        return new ModuleHost() {
            public void recordUpdate(String taskId, TaskUpdate update) { CapabilityCenter.get(application).recordUpdate(taskId, update); }
            public cn.jianapp.contract.Response dispatchFromHostUi(Activity activity, Request request) {
                return CapabilityCenter.get(application).dispatchFromHostUi(activity, request);
            }
            public void releaseInput(String taskId) { CapabilityCenter.get(application).releaseInput(taskId); }
        };
    }
}
