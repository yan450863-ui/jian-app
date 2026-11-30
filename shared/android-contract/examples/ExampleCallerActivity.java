package cn.jianapp.contract.example;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import cn.jianapp.contract.Capability;
import cn.jianapp.contract.ErrorCode;
import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.Response;
import cn.jianapp.contract.TaskSnapshot;
import cn.jianapp.contract.android.CapabilityClient;
import cn.jianapp.contract.android.IntentCodec;

import java.util.Collections;
import java.util.UUID;

/**
 * Small same-signature caller for manual integration checks.
 *
 * A task is created only by an explicit user click. This example never logs the
 * entered URL and does not automatically start a task after restoration.
 */
public final class ExampleCallerActivity extends Activity {
    private static final int REQUEST_LIST = 1001;
    private static final int REQUEST_START = 1002;
    private static final int REQUEST_STATUS = 1003;
    private static final int REQUEST_CANCEL = 1004;

    private static final String STATE_TASK_ID = "example.taskId";
    private static final String STATE_CAPABILITY_ID = "example.capabilityId";
    private static final String STATE_OUTPUT = "example.output";
    private static final String STATE_PENDING_CODE = "example.pendingCode";
    private static final String STATE_PENDING_INTENT = "example.pendingIntent";

    private CapabilityClient client;
    private Request pending;
    private int pendingRequestCode = -1;
    private String taskId;
    private String capabilityId;

    private EditText urlInput;
    private Button listButton;
    private Button startButton;
    private Button statusButton;
    private Button cancelButton;
    private TextView output;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        client = new CapabilityClient(this);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("简系列能力调用示例");
        title.setTextSize(22);
        title.setTextColor(Color.rgb(20, 55, 60));
        column.addView(title, matchWrap());

        TextView hint = new TextView(this);
        hint.setText("先发现能力。下载任务必须由用户明确发起。");
        hint.setTextSize(14);
        hint.setTextColor(Color.DKGRAY);
        column.addView(hint, matchWrap());

        listButton = new Button(this);
        listButton.setText("发现能力");
        listButton.setOnClickListener(v -> requestList());
        column.addView(listButton, matchWrap());

        urlInput = new EditText(this);
        urlInput.setHint("https://");
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        column.addView(urlInput, matchWrap());

        startButton = new Button(this);
        startButton.setText("下载此链接");
        startButton.setOnClickListener(v -> requestStart());
        column.addView(startButton, matchWrap());

        LinearLayout taskButtons = new LinearLayout(this);
        taskButtons.setOrientation(LinearLayout.HORIZONTAL);
        statusButton = new Button(this);
        statusButton.setText("查询任务");
        statusButton.setOnClickListener(v -> requestStatus());
        taskButtons.addView(statusButton, weightWrap(1));
        cancelButton = new Button(this);
        cancelButton.setText("取消任务");
        cancelButton.setOnClickListener(v -> requestCancel());
        taskButtons.addView(cancelButton, weightWrap(1));
        column.addView(taskButtons, matchWrap());

        output = new TextView(this);
        output.setTextSize(14);
        output.setTextColor(Color.DKGRAY);
        output.setPadding(0, dp(16), 0, dp(16));
        output.setText("尚未请求。输入链接后点击“下载此链接”，"
                + "或先点击“发现能力”。");
        column.addView(output, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(column, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        restoreState(savedInstanceState);
        setActionState();
    }

    private void requestList() {
        launch(Request.list("example-list-" + UUID.randomUUID()), REQUEST_LIST);
    }

    private void requestStart() {
        String url = urlInput.getText().toString().trim();
        if (url.isEmpty()) {
            output.setText("请输入下载链接。");
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            output.setText("仅支持 http:// 或 https:// 链接。");
            return;
        }
        Request request = Request.start("example-download-" + UUID.randomUUID(),
                Protocol.DOWNLOAD_HTTP, url, null, Collections.emptyMap());
        launch(request, REQUEST_START);
    }

    private void requestStatus() {
        if (!hasTask()) {
            output.setText("尚未启动下载任务，请先点击“下载此链接”。");
            return;
        }
        launch(Request.task("example-status-" + UUID.randomUUID(),
                Protocol.STATUS, capabilityId, taskId), REQUEST_STATUS);
    }

    private void requestCancel() {
        if (!hasTask()) {
            output.setText("尚未启动下载任务，请先点击“下载此链接”。");
            return;
        }
        launch(Request.task("example-cancel-" + UUID.randomUUID(),
                Protocol.CANCEL, capabilityId, taskId), REQUEST_CANCEL);
    }

    private void launch(Request request, int requestCode) {
        pending = request;
        pendingRequestCode = requestCode;
        setActionState();
        try {
            client.launch(this, request, requestCode);
        } catch (CapabilityClient.ClientException failure) {
            pending = null;
            pendingRequestCode = -1;
            setActionState();
            output.setText("调用不可用：" + failure.reason + "\n" + failure.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (pending == null || requestCode != pendingRequestCode) {
            pending = null;
            pendingRequestCode = -1;
            setActionState();
            output.setText("收到未知或过期的调用结果。");
            return;
        }
        Request completed = pending;
        pending = null;
        pendingRequestCode = -1;
        setActionState();

        if (resultCode != RESULT_OK) {
            output.setText("调用已取消或未返回结果。");
            return;
        }
        try {
            Response response = client.decodeResult(data, completed);
            renderResponse(response);
        } catch (CapabilityClient.ClientException failure) {
            output.setText("响应无效：" + failure.reason + "\n" + failure.getMessage());
        }
    }

    private void renderResponse(Response response) {
        StringBuilder text = new StringBuilder();
        text.append("协议 ").append(response.protocolVersion)
                .append(" · ").append(response.errorCode).append('\n');
        if (!response.message.isEmpty()) text.append(response.message).append('\n');

        if (response.task != null) {
            TaskSnapshot task = response.task;
            taskId = task.taskId;
            capabilityId = task.capabilityId;
            text.append("任务 ").append(task.taskId).append('\n')
                    .append("状态 ").append(task.state)
                    .append(" · 进度 ").append(progressText(task.progress)).append('\n');
            if (task.errorCode != ErrorCode.OK) {
                text.append("错误 ").append(task.errorCode).append('\n');
            }
            if (!task.message.isEmpty()) text.append(task.message).append('\n');
        } else if (!response.capabilities.isEmpty()) {
            for (Capability capability : response.capabilities) {
                text.append(capability.id).append(" · ")
                        .append(capability.available ? "可用" : "不可用")
                        .append(" · ").append(capability.moduleId).append('\n');
            }
        }
        output.setText(text.toString());
    }

    private boolean hasTask() {
        return taskId != null && !taskId.isEmpty()
                && capabilityId != null && !capabilityId.isEmpty();
    }

    private void setActionState() {
        boolean idle = pending == null;
        listButton.setEnabled(idle);
        startButton.setEnabled(idle);
        statusButton.setEnabled(idle);
        cancelButton.setEnabled(idle);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_TASK_ID, taskId);
        outState.putString(STATE_CAPABILITY_ID, capabilityId);
        outState.putString(STATE_OUTPUT, output.getText().toString());
        outState.putInt(STATE_PENDING_CODE, pendingRequestCode);
        if (pending != null) {
            try {
                outState.putParcelable(STATE_PENDING_INTENT,
                        IntentCodec.encodeRequest(pending));
            } catch (RuntimeException ignored) {
                // A malformed in-memory request is not restored; no URL is logged.
            }
        }
    }

    private void restoreState(Bundle saved) {
        if (saved == null) return;
        taskId = saved.getString(STATE_TASK_ID);
        capabilityId = saved.getString(STATE_CAPABILITY_ID);
        String savedOutput = saved.getString(STATE_OUTPUT);
        if (savedOutput != null) output.setText(savedOutput);
        pendingRequestCode = saved.getInt(STATE_PENDING_CODE, -1);
        Intent pendingIntent = saved.getParcelable(STATE_PENDING_INTENT);
        if (pendingIntent != null) {
            try {
                pending = IntentCodec.decodeRequest(pendingIntent);
            } catch (RuntimeException ignored) {
                pending = null;
                pendingRequestCode = -1;
            }
        }
    }

    private static String progressText(int progress) {
        return progress < 0 ? "未知" : progress + "%";
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightWrap(int weight) {
        return new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
