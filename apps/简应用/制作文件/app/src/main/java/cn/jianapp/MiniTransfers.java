// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import java.io.*;
import java.util.concurrent.ExecutorService;

/** Send only a specific version of the program, with no WebView data or grants. */
final class MiniTransfers {
    private static final int SAVE = 752;
    private final Activity activity;
    private final ExecutorService worker;
    private boolean busy;
    private Uri saving;

    MiniTransfers(Activity activity, ExecutorService worker, Bundle state) {
        this.activity = activity;
        this.worker = worker;
        if (state != null) saving = state.getParcelable("saving");
    }

    void saveState(Bundle state) { state.putParcelable("saving", saving); }

    void result(int request, int status, Intent data) {
        if (request != SAVE) return;
        Uri original = saving;
        saving = null;
        Uri selected = status == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (original == null || selected == null) return;
        if (!"content".equals(selected.getScheme()) || selected.getAuthority() == null) {
            ToolUi.error(activity, "请选择系统文件管理器中的文件。"); return;
        }
        var provider = activity.getPackageManager().resolveContentProvider(selected.getAuthority(), 0);
        if (provider == null || activity.getPackageName().equals(provider.packageName)) {
            ToolUi.error(activity, "请选择其他保存位置。"); return;
        }
        busy = true;
        worker.execute(() -> {
            try {
                var resolver = activity.getContentResolver();
                try (InputStream in = resolver.openInputStream(original)) {
                    if (in == null) throw new IOException();
                    try (OutputStream out = resolver.openOutputStream(selected, "wt")) {
                        if (out == null) throw new IOException();
                        byte[] bytes = new byte[16384];
                        for (int n; (n = in.read(bytes)) >= 0;) out.write(bytes, 0, n);
                    }
                }
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (alive()) Toast.makeText(activity, "已保存模块包，不含个人数据", Toast.LENGTH_SHORT).show();
                });
            } catch (IOException | RuntimeException failure) { failed("未能保存完整模块包，请检查目标文件。"); }
        });
    }

    void send(String id, String hash, boolean save) {
        if (busy || !alive()) return;
        busy = true;
        worker.execute(() -> {
            try {
                MiniStore.Record record = new MiniStore(activity).get(id);
                if (record == null || !record.hash.equals(hash)) throw new IOException();
                MiniStore.verify(record);
                activity.runOnUiThread(() -> {
                    busy = false;
                    if (!alive()) return;
                    try {
                        if (save) {
                            saving = MiniShareProvider.uri(activity, record);
                            activity.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                                    .putExtra(Intent.EXTRA_TITLE, MiniShareProvider.filename(record)), SAVE);
                        } else activity.startActivity(MiniShareProvider.share(activity, record));
                    } catch (RuntimeException e) { saving = null; ToolUi.error(activity, "系统无法执行此操作。"); }
                });
            } catch (IOException | RuntimeException e) { failed("程序包不可用或已变化，请重新检查。"); }
        });
    }

    private void failed(String message) {
        activity.runOnUiThread(() -> { busy = false; if (alive()) ToolUi.error(activity, message); });
    }
    private boolean alive() { return !activity.isDestroyed() && !activity.isFinishing(); }
}
