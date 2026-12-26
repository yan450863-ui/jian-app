// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.AlertDialog;
import android.os.Bundle;
import android.content.Intent;
import android.widget.Toast;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Personal rows are part of the host's normal module list. No second picker or launch page. */
final class PersonalModuleRows {
    record Row(String id, String name, int version, boolean legacy, String hash,
               int restoreVersion, String problem, String source, AuthorSource author, boolean subscribed) { }

    private final ModuleManagerActivity activity;
    private final PersonalModuleStore store;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final MiniTransfers transfers;
    private final Runnable changed;
    private int generation;
    private boolean changing;
    private AlertDialog dialog;
    private List<Row> rows = List.of();
    private String warning = "";

    PersonalModuleRows(ModuleManagerActivity activity, Bundle state, Runnable changed) {
        this.activity = activity;
        this.changed = changed;
        store = new PersonalModuleStore(activity);
        transfers = new MiniTransfers(activity, worker, state);
    }

    void saveState(Bundle state) { transfers.saveState(state); }
    void result(int request, int status, Intent data) { transfers.result(request, status, data); }
    List<Row> rows() { return rows; }
    String warning() { return warning; }

    void reload() {
        if (changing || !alive()) return;
        final int request = ++generation;
        worker.execute(() -> {
            List<Row> snapshot = new ArrayList<>();
            List<String> issues = new ArrayList<>();
            try {
                for (MiniStore.Entry entry : new MiniStore(activity).library()) {
                    MiniStore.Record item = entry.current, old = entry.previous;
                    String problem = !item.available() ? "程序包缺失或不完整"
                            : !item.info.runnable() ? "需要当前版本暂不支持的功能" : "";
                    boolean canRestore = old != null && old.available() && old.info.runnable()
                            && old.info.dataVersion == item.info.dataVersion;
                    AuthorSource author = AuthorSource.from(item);
                    snapshot.add(new Row(item.info.id, item.info.name, item.version, false, item.hash,
                            canRestore ? old.version : 0, problem, "share".equals(item.source) ? "本地文件" : "SugarDot",
                            author, author != null && author.enabled(activity, item.info.id)));
                }
            } catch (IOException | RuntimeException failure) { issues.add("个人模块目录暂不可用，已保留原有记录。"); }
            try {
                for (String id : store.ids()) {
                    try {
                        PersonalModuleStore.Summary item = store.summary(id);
                        if (item != null) snapshot.add(new Row(id, item.name(), item.version(), true, "",
                                item.canRollback() ? -1 : 0, "", "网页模块", null, false));
                    } catch (IOException | RuntimeException failure) { issues.add("网页模块“" + id + "”暂时无法读取。"); }
                }
            } catch (IOException | RuntimeException failure) { issues.add("网页模块列表暂不可用。"); }
            String note = String.join("\n", issues);
            activity.runOnUiThread(() -> {
                if (request != generation || !alive() || rows.equals(snapshot) && warning.equals(note)) return;
                rows = snapshot;
                warning = note;
                changed.run();
            });
        });
    }

    void open(Row row) {
        if (changing || !row.problem.isEmpty()) return;
        if (!row.legacy) {
            activity.startActivity(MiniPackageRunActivity.intent(activity, row.id)
                    .putExtra("version", row.version).putExtra("sha256", row.hash));
            return;
        }
        int request = ++generation;
        worker.execute(() -> {
            PersonalModule loaded;
            try { loaded = store.get(row.id); } catch (IOException | RuntimeException unavailable) { loaded = null; }
            PersonalModule module = loaded;
            activity.runOnUiThread(() -> {
                if (request != generation || !alive() || !activity.hasWindowFocus()) return;
                if (module == null || module.version != row.version) {
                    toast("模块已变化，请重新打开"); reload(); return;
                }
                activity.startActivity(PersonalModuleRunActivity.intent(activity, module, false));
            });
        });
    }

    void send(Row row, boolean save) { if (!changing) transfers.send(row.id, row.hash, save); }

    static String restoreTitle(Row row) {
        return row.legacy ? "恢复上一版" : "恢复到 v" + row.restoreVersion;
    }

    void confirm(Row row, boolean restore) {
        if (changing || !alive()) return;
        String title = restore ? "将“" + row.name + "”" + restoreTitle(row) + "？" : "移除“" + row.name + "”？";
        dialog = new AlertDialog.Builder(activity).setTitle(title)
                .setMessage(restore ? "只恢复程序，保留本地数据。" : "移除程序及历史版本，保留本地数据。")
                .setNegativeButton("取消", null)
                .setPositiveButton(restore ? "恢复" : "移除", (d, which) -> change(row, restore)).show();
    }

    private void change(Row row, boolean restore) {
        if (changing || !alive()) return;
        changing = true;
        generation++;
        worker.execute(() -> {
            String message;
            try {
                if (row.legacy) {
                    if (restore) store.rollback(row.id, row.version); else store.remove(row.id, row.version);
                } else {
                    MiniStore installed = new MiniStore(activity);
                    if (restore) installed.rollback(row.id, row.version, row.hash);
                    else installed.remove(row.id, row.version, row.hash);
                }
                ModuleUpdates.invalidate();
                message = restore ? "已恢复" : "已移除";
            } catch (MiniPackage.Failure | MiniStore.Conflict failure) { message = failure.getMessage(); }
            catch (IOException | RuntimeException failure) { message = "请检查程序版本后重试"; }
            String result = message;
            activity.runOnUiThread(() -> {
                if (!alive()) return;
                changing = false;
                toast(result);
                reload();
            });
        });
    }

    private boolean alive() { return !activity.isDestroyed() && !activity.isFinishing(); }
    private void toast(String value) { Toast.makeText(activity, value, Toast.LENGTH_SHORT).show(); }
    void close() {
        generation++;
        if (dialog != null) dialog.dismiss();
        worker.shutdown();
    }
}
