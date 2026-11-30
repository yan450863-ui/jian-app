// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.*;
import java.util.*;

public final class ApkModule implements ModuleContribution {
    public static final String EXPORT = "apk.export";
    @Override public String id() { return "apk"; }
    @Override public void initialize(Context context, ModuleHost host) { ApkExportTasks.get(context).configure(host); }
    public static Capability capability(Context context) {
        ApkExportTasks tasks = ApkExportTasks.get(context);
        boolean ready = tasks.ready() && ModuleDataStore.installed(context, "apk") && !ModuleRuntime.needsRestart("apk");
        return new Capability(EXPORT, "apk", ModuleDataStore.metadata(context, "apk").optLong("versionCode", 0), 1, 1, ready,
                ready ? "" : "安装包模块尚未就绪或更新后需重启。", Collections.emptyList(), Collections.emptyList(), true,
                CapabilitySpec.noInput(EXPORT, "导出安装包", "按包名和版本号导出已安装应用的原始APK或全部split的APKS；不含应用数据、不重签名、不安装软件。结果保存在简应用内，可在导出页面管理。",
                        CapabilitySpec.Completion.BACKGROUND_RESULT, Arrays.asList(CapabilitySpec.Effect.CREATE_OUTPUT),
                        ParameterSpec.packageName("packageName", "用户明确指定的已安装应用包名", true),
                        ParameterSpec.unsignedDecimal("versionCode", "预期已安装版本号，变化时拒绝导出", true, 18)));
    }
    @Override public void register(Activity activity, CapabilityRegistry registry) {
        if (!ModuleDataStore.installed(activity, "apk")) return;
        ApkExportTasks tasks = ApkExportTasks.get(activity);
        registry.register(capability(activity), new CapabilityHandler() {
            public TaskUpdate start(String id, Request request) { return tasks.start(id, request); }
            public TaskUpdate status(TaskSnapshot previous) { return tasks.status(previous.taskId); }
            public TaskUpdate cancel(TaskSnapshot previous) { tasks.cancel(previous.taskId); return tasks.status(previous.taskId); }
        });
    }
}
