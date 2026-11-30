// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.*;
/** Owns the existing documents handoff; never depends on the host application classes. */
public final class DocumentsModule implements InputConsumerContribution {
    private static final long DOCUMENTS_MIN_VERSION_CODE = 4;
    private static final String DOCUMENT_HANDOFF_PREFERENCES = "ecosystem-document-handoffs-v1";
    private static final List<String> DOCUMENT_MIME_TYPES = Collections.unmodifiableList(
            Arrays.asList(
                    "text/*",
                    "application/json",
                    "application/xml",
                    "application/octet-stream"));

    private ModuleHost host;
    @Override public String id() { return "documents"; }
    @Override public void initialize(Context application, ModuleHost host) { this.host = host; }
    @Override public boolean consumerReleased(Context context, String taskId, ModuleHost host) {
        return PersistentHandoffHandler.consumerReleased(context, taskId, DOCUMENT_HANDOFF_PREFERENCES, host);
    }
    @Override public void recoverConsumerReleases(Context context, ModuleHost host) {
        PersistentHandoffHandler.recoverConsumerReleases(context, DOCUMENT_HANDOFF_PREFERENCES, host);
    }

    public void register(Activity activity, CapabilityRegistry registry) {
        if (!ModuleDataStore.installed(activity, "documents")) return;

        long versionCode = moduleVersionCode(activity, "documents");
        boolean currentPack = versionCode >= DOCUMENTS_MIN_VERSION_CODE;
        boolean ready = !ModuleRuntime.needsRestart("documents");
        boolean available = currentPack && ready;
        String reason;
        if (!currentPack) {
            reason = "请更新文档编辑数据包后使用。";
        } else if (!ready) {
            reason = "文档编辑数据包更新后需重新打开简应用。";
        } else {
            reason = "";
        }

        Capability capability = new Capability(
                Protocol.DOCUMENT_EDIT,
                "documents",
                versionCode,
                Protocol.MIN_VERSION,
                Protocol.MAX_VERSION,
                available,
                reason,
                Collections.singletonList("content"),
                DOCUMENT_MIME_TYPES,
                false);
        registry.register(capability, new DocumentHandoffHandler(activity, capability, host));
    }

    private static long moduleVersionCode(Context context, String moduleId) {
        long value = ModuleDataStore.metadata(context, moduleId).optLong("versionCode", 0L);
        return value > 0L ? value : 0L;
    }

    private static final class DocumentHandoffHandler extends PersistentHandoffHandler {
        DocumentHandoffHandler(Activity activity, Capability capability, ModuleHost host) {
            super(
                    activity,
                    capability,
                    host,
                    DOCUMENT_HANDOFF_PREFERENCES,
                    "文档界面可能已交接，等待消费者关闭后确认。",
                    "无法打开文档编辑界面，请检查文件读取授权后重试。");
        }

        @Override
        protected Intent createIntent(String taskId, Request request) {
            Uri uri = Uri.parse(request.input);
            Intent intent = viewIntent(
                    activity,
                    MarkdownActivity.class,
                    uri,
                    request.mimeType,
                    "文档");
            intent.putExtra(EXTRA_TASK_ID, taskId);
            return intent;
        }
    }

    private static Intent viewIntent(
            Activity activity,
            Class<? extends Activity> target,
            Uri uri,
            String mimeType,
            String clipLabel) {
        Intent intent = new Intent(activity, target).setAction(Intent.ACTION_VIEW);
        if (mimeType == null || mimeType.isEmpty()) {
            intent.setData(uri);
        } else {
            intent.setDataAndType(uri, mimeType);
        }
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri(clipLabel, uri));
        }
        return intent;
    }
}
