package cn.jianapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** In-host facade; external apps target ViewerOpenActivity with a temporary read grant. */
public final class ViewerEntry {
    public static final String EXTERNAL_ACTIVITY = "cn.jianapp.ViewerOpenActivity";
    public static final String EXTRA_ERROR_CODE = "cn.jianapp.viewer.error_code";
    public static final String EXTRA_ERROR_MESSAGE = "cn.jianapp.viewer.error_message";
    /** Host lifecycle bridge releases a staged task input when this viewer truly finishes. */
    public static final String EXTRA_TASK_ID = "cn.jianapp.ecosystem.TASK_ID";
    static final String EXTRA_PERSIST_PICKER_READ = "cn.jianapp.viewer.PERSIST_PICKER_READ";
    private ViewerEntry() { }

    public static Intent intent(Context context, Uri uri, String mime) {
        Intent intent = new Intent(context, uri == null ? FileWorkspaceActivity.class : FileViewerActivity.class);
        if (uri != null) {
            if (!"content".equals(uri.getScheme())) throw new IllegalArgumentException("查看器仅接受 content URI");
            intent.setAction(Intent.ACTION_VIEW).setDataAndType(uri, mime == null ? "application/octet-stream" : mime);
            intent.setClipData(ClipData.newRawUri("待查看文件", uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }
    public static void open(Context context, Uri uri, String mime) { context.startActivity(intent(context, uri, mime)); }
    public static void openPicker(Context context) { open(context, null, null); }

    public static Intent intent(Context context, Uri uri, String mime, String taskId) {
        Intent result = intent(context, uri, mime);
        if (taskId != null) {
            if (!validTaskId(taskId)) throw new IllegalArgumentException("暂存任务标识无效");
            result.putExtra(EXTRA_TASK_ID, taskId);
        }
        return result;
    }
    static boolean validTaskId(String taskId) {
        return taskId != null && taskId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }
}
