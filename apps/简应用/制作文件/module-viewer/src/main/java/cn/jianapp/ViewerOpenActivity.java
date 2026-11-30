package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;

/** Small public boundary: never expose the host's private providers to arbitrary callers. */
public final class ViewerOpenActivity extends Activity {
    private String acceptedTaskId;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent incoming = getIntent();
            String taskId = incoming.getStringExtra(ViewerEntry.EXTRA_TASK_ID);
            incoming.removeExtra(ViewerEntry.EXTRA_TASK_ID);
            String caller = getCallingPackage();
            boolean trusted = caller != null && getPackageManager().checkSignatures(getPackageName(), caller) == PackageManager.SIGNATURE_MATCH;
            if (taskId != null) {
                if (!trusted || !ViewerEntry.validTaskId(taskId)) throw new IllegalArgumentException("暂存任务必须由可信调用方使用结果式调用打开。");
                acceptedTaskId = taskId;
            }
            Uri uri = incoming.getData();
            if (!Intent.ACTION_VIEW.equals(incoming.getAction()) || uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null || uri.getUserInfo() != null)
                throw new IllegalArgumentException("请从文件管理器选择文件并授予临时读取权限。");
            if ((incoming.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0)
                throw new IllegalArgumentException("来源应用未附带临时读取授权，请重新使用“其他应用打开”。");
            ProviderInfo provider = getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
            // Package visibility may hide external providers; resolver access remains authoritative.
            if (uri.getAuthority().equals(getPackageName()) || uri.getAuthority().startsWith(getPackageName() + ".") || (provider != null && provider.applicationInfo.uid == getApplicationInfo().uid))
                throw new IllegalArgumentException("此来源只能从简应用内部打开。");
            Intent target = ViewerEntry.intent(this, uri, incoming.getType(), trusted ? taskId : null);
            if (getCallingActivity() != null) target.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
            if (trusted) { launch(target, taskId); return; }
            // API 26 cannot reliably identify a non-result Activity caller. Do not read using
            // the host's ambient grants until the user explicitly accepts this external URI.
            LinearLayout page = ToolUi.page(this, "打开外部文件");
            ToolUi.add(this, page, ToolUi.status(this, "外部应用请求打开文件。\n文件提供方：" + ViewerSession.safeName(uri.getAuthority()) + "\n确认后进行只读预览，请仅打开你刚刚选择的文件。"), 12);
            ToolUi.add(this, page, ToolUi.primary(this, "打开只读预览", () -> launch(target, null)), 16);
            ToolUi.add(this, page, ToolUi.button(this, "取消", this::finish), 10);
        } catch (RuntimeException error) {
            releaseAcceptedTask();
            String message = error instanceof IllegalArgumentException ? error.getMessage() : "无法打开文件，请返回来源应用重新授予读取权限。";
            setResult(RESULT_CANCELED, new Intent().putExtra(ViewerEntry.EXTRA_ERROR_CODE, "INVALID_INPUT").putExtra(ViewerEntry.EXTRA_ERROR_MESSAGE, message));
            LinearLayout page = ToolUi.page(this, "文件查看器");
            ToolUi.add(this, page, ToolUi.status(this, message), 12);
        }
    }

    private void launch(Intent target, String taskId) {
        try { startActivity(target); acceptedTaskId = null; finish(); }
        catch (RuntimeException failure) {
            releaseAcceptedTask();
            setResult(RESULT_CANCELED, new Intent().putExtra(ViewerEntry.EXTRA_ERROR_CODE, "OPEN_FAILED"));
            ToolUi.error(this, "无法打开查看界面，请返回来源应用重试。");
        }
    }
    private void releaseAcceptedTask() {
        String taskId = acceptedTaskId; acceptedTaskId = null;
        if (taskId != null) ModuleRuntime.releaseTaskInput(taskId);
    }
}
