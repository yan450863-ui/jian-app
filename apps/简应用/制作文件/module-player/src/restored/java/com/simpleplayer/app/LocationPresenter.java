package com.simpleplayer.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.widget.*;
import java.util.concurrent.*;

/** Never launches a directory picker or changes the media session. */
final class LocationPresenter {
    private final Activity activity;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AlertDialog pending;
    private int generation;
    LocationPresenter(Activity activity) { this.activity = activity; }

    void open(Uri uri, String referrer) {
        int request = ++generation;
        pending = new AlertDialog.Builder(activity).setTitle("文件所在位置")
            .setMessage("正在读取来源信息…").setNegativeButton("取消", (d, w) -> generation++).create();
        pending.setOnCancelListener(d -> generation++);
        pending.show();
        style(pending);
        worker.execute(() -> {
            SourceLocation location = SourceLocation.resolve(activity, uri);
            handler.post(() -> {
                if (request != generation || activity.isDestroyed() || activity.isFinishing()) return;
                pending.dismiss(); pending = null;
                if (location.directory != null) {
                    // Directory ACTION_VIEW is a navigation request, not a file-selection dialog.
                    // No invented URI permission is forwarded to another app.
                    Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(location.directory,
                        DocumentsContract.Document.MIME_TYPE_DIR);
                    try { activity.startActivity(view); return; }
                    catch (ActivityNotFoundException | SecurityException e) {
                        location.reason = "系统未提供可用的目录跳转方式。\n" + location.reason;
                    }
                }
                if (location.children != null) showDirectory(location);
                else showInformation(location, referrer);
            });
        });
    }

    private void copy(String value) {
        ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE))
            .setPrimaryClip(ClipData.newPlainText("视频来源", value));
        Toast.makeText(activity, "已复制", Toast.LENGTH_SHORT).show();
    }

    private void showDirectory(SourceLocation location) {
        String path = location.path != null ? location.path : location.directory.toString();
        String[] names = location.children.isEmpty() ? new String[]{"目录中没有当前可访问的文件"} : location.children.toArray(new String[0]);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("所在目录（只读）")
            .setItems(names, null)
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制路径", (d, w) -> copy(path))
            .setNegativeButton("文件信息", (d, w) -> showInformation(location, null)).show();
        style(dialog);
    }

    private void showInformation(SourceLocation location, String referrer) {
        String label = location.network ? "复制视频网址" : location.path != null ? "复制路径" : "复制视频 URI";
        String value = location.path != null ? location.path : String.valueOf(location.source);
        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(location.network ? "视频网址" : "文件所在位置")
            .setMessage(location.describe(referrer)).setPositiveButton("关闭", null)
            .setNeutralButton(label, (d, w) -> copy(value)).show();
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) { message.setTextIsSelectable(true); message.setTextSize(14); }
        style(dialog);
    }

    private void style(AlertDialog dialog) {
        float density = activity.getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable glass = new android.graphics.drawable.GradientDrawable();
        glass.setColor(0xf018201e); glass.setCornerRadius(18 * density); glass.setStroke(1, 0x25FFFFFF);
        dialog.getWindow().setBackgroundDrawable(glass);
        dialog.getWindow().setLayout(Math.min((int) (420 * density),
            activity.getResources().getDisplayMetrics().widthPixels - (int) (32 * density)), -2);
        dialog.getWindow().setDimAmount(.2f);
        for(int which:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL}){
            Button button=dialog.getButton(which);if(button!=null){button.setTextColor(0xff55bdb0);button.setMinHeight(Math.round(48*density));}
        }
    }

    void dispose() {
        generation++; worker.shutdownNow(); handler.removeCallbacksAndMessages(null);
        if (pending != null) pending.dismiss();
    }
}
