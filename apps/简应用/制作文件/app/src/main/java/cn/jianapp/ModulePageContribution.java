// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.ModuleContribution;
import cn.jianapp.ecosystem.CapabilityCenter;
import java.util.*;

/** Reviewed legacy page adapters. Only opens the existing UI; never claims its business operation finished. */
final class ModulePageContribution implements ModuleContribution {
    private static final String PREFS = "module-page-handoffs-v1", TASK = "cn.jianapp.module.OPEN_TASK";
    private static final Set<String> PENDING = Collections.synchronizedSet(new HashSet<>());
    private final String moduleId;
    ModulePageContribution(String moduleId) {
        if (!Arrays.asList("files", "apk", "bili", "pdf").contains(moduleId)) throw new IllegalArgumentException();
        this.moduleId = moduleId;
    }
    @Override public String id() { return moduleId; }
    @Override public void register(Activity activity, CapabilityRegistry registry) {
        ModuleCatalog.Definition module = ModuleCatalog.find(moduleId);
        boolean builtIn = module.packaging == ModuleCatalog.Packaging.BUILT_IN;
        if (!builtIn && !ModuleDataStore.installed(activity, moduleId)) return;
        boolean available = builtIn || !ModuleRuntime.needsRestart(moduleId);
        String description = switch (moduleId) {
            case "files" -> "打开文件管理器，由用户在已授权目录中选择操作；不会自动复制、移动或删除文件。";
            case "apk" -> "打开安装包导出页面，由用户选择应用及保存位置；完成只表示打开页面，不表示APK已导出。";
            case "bili" -> "打开B站下载页面，页面可能联网核验已有登录状态；登录、选择视频和下载由用户操作，不返回凭据。";
            default -> "打开Word转PDF页面，由用户选择文档和输出位置；完成只表示打开页面，不表示转换已完成。";
        };
        CapabilitySpec spec = CapabilitySpec.noInput(moduleId + ".open", "打开" + module.title, description,
                CapabilitySpec.Completion.INTERACTIVE_HANDOFF, moduleId.equals("bili")
                        ? Arrays.asList(CapabilitySpec.Effect.OPEN_UI, CapabilitySpec.Effect.NETWORK)
                        : Collections.singletonList(CapabilitySpec.Effect.OPEN_UI));
        Capability capability = new Capability(spec.id, moduleId, builtIn ? 1 : ModuleDataStore.metadata(activity, moduleId).optLong("versionCode", 0),
                1, 1, available, available ? "" : "数据包更新后需重新打开简应用。", Collections.emptyList(), Collections.emptyList(), false, spec);
        registry.register(capability, new Handler(activity, module, capability));
    }

    /** Application calls after ModuleRuntime.enter(), so a completed page handoff can safely release its task lease. */
    static void created(Activity activity) {
        String id = activity.getIntent().getStringExtra(TASK);
        if (!valid(id)) return;
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String moduleId = prefs.getString(id + ".module", "");
        ModuleCatalog.Definition module = ModuleCatalog.find(moduleId);
        if (module == null || !module.entryActivity.equals(activity.getClass().getName())) return;
        String state = prefs.getString(id + ".state", "");
        if (!state.equals("PREPARED") && !state.equals("OPENED")) return;
        // Creation itself is authoritative in this process; failure to persist remains recoverable/uncertain next start.
        prefs.edit().putString(id + ".state", "OPENED").commit();
        PENDING.remove(id);
        CapabilityCenter.get(activity).recordUpdate(id, opened());
    }
    private static boolean valid(String id) { return id != null && id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"); }
    private static TaskUpdate opened() {
        return new TaskUpdate(TaskState.COMPLETED, 100, ErrorCode.OK, "模块页面已打开，具体操作由用户继续完成。", null, Collections.emptyMap());
    }
    private static final class Handler implements CapabilityHandler {
        private final Activity activity;
        private final ModuleCatalog.Definition module;
        private final Capability capability;
        Handler(Activity activity, ModuleCatalog.Definition module, Capability capability) {
            this.activity = activity; this.module = module; this.capability = capability;
        }
        private SharedPreferences prefs() { return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
        public TaskUpdate start(String id, Request request) {
            if (!valid(id) || !RequestValidator.validInput(request, capability)) return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "页面参数无效。");
            if (prefs().contains(id + ".state")) return state(id);
            SharedPreferences.Editor edit = prefs().edit();
            List<String> completed = new ArrayList<>(); int total = 0;
            for (Map.Entry<String, ?> entry : prefs().getAll().entrySet()) if (entry.getKey().endsWith(".state")) {
                total++;
                if ("OPENED".equals(entry.getValue()) || "FAILED".equals(entry.getValue())) completed.add(entry.getKey().substring(0, entry.getKey().length() - 6));
            }
            completed.sort(Comparator.comparingLong(key -> prefs().getLong(key + ".time", 0)));
            for (String old : completed) {
                if (total < 128) break;
                edit.remove(old + ".state").remove(old + ".module").remove(old + ".time"); total--;
            }
            if (total >= 128) return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "页面交接记录待恢复，请稍后重试。");
            if (!edit.putString(id + ".state", "PREPARED").putString(id + ".module", module.id)
                    .putLong(id + ".time", System.currentTimeMillis()).commit())
                return TaskUpdate.failed(ErrorCode.INTERNAL_ERROR, "无法保存交接记录，未打开页面。");
            PENDING.add(id);
            try {
                activity.startActivity(new Intent(Intent.ACTION_MAIN).setClassName(activity, module.entryActivity).putExtra(TASK, id));
            } catch (RuntimeException failure) {
                PENDING.remove(id); prefs().edit().putString(id + ".state", "FAILED").commit();
                return TaskUpdate.failed(ErrorCode.TASK_FAILED, "模块页面无法打开，请检查安装状态。");
            }
            return TaskUpdate.running(id, -1);
        }
        public TaskUpdate status(TaskSnapshot previous) { return state(previous.taskId); }
        public TaskUpdate cancel(TaskSnapshot previous) { throw new UnsupportedOperationException("Page handoff cannot be cancelled as a background task"); }
        private TaskUpdate state(String id) {
            if ("OPENED".equals(prefs().getString(id + ".state", ""))) return opened();
            if (PENDING.contains(id)) return TaskUpdate.running(id, -1);
            // Never replay a possibly launched UI after process loss.
            prefs().edit().putString(id + ".state", "FAILED").commit();
            return TaskUpdate.failed(ErrorCode.TASK_FAILED, "页面交接未获确认，未自动重新打开。请检查应用当前页面。");
        }
    }
}
