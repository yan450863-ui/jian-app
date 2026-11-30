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
/** Owns the existing player handoff; never depends on the host application classes. */
public final class PlayerModule implements InputConsumerContribution {
    private static final String PLAYER_HANDOFF_PREFERENCES = "ecosystem-player-handoffs-v1";
    private static final String LEGACY_PLAYER_TASK_ID = "taskId";
    private static final String PLAYER_POSITION_MS = "positionMs";
    private static final List<String> MEDIA_MIME_TYPES = Collections.unmodifiableList(
            Arrays.asList(
                    "video/*",
                    "audio/*",
                    "application/ogg",
                    "application/mp4",
                    "application/x-matroska",
                    "application/vnd.apple.mpegurl",
                    "application/x-mpegurl",
                    "audio/mpegurl",
                    "audio/x-mpegurl",
                    "application/octet-stream"));


    private ModuleHost host;
    @Override public String id() { return "player"; }
    @Override public void initialize(Context application, ModuleHost host) { this.host = host; }
    @Override public boolean consumerReleased(Context context, String taskId, ModuleHost host) {
        return PersistentHandoffHandler.consumerReleased(context, taskId, PLAYER_HANDOFF_PREFERENCES, host);
    }
    @Override public void recoverConsumerReleases(Context context, ModuleHost host) {
        PersistentHandoffHandler.recoverConsumerReleases(context, PLAYER_HANDOFF_PREFERENCES, host);
    }

    public void register(Activity activity, CapabilityRegistry registry) {
        if (!ModuleDataStore.installed(activity, "player")) return;

        long versionCode = moduleVersionCode(activity, "player");
        boolean metadataValid = versionCode > 0;
        boolean ready = !ModuleRuntime.needsRestart("player");
        boolean available = metadataValid && ready;
        String reason;
        if (!metadataValid) {
            reason = "播放器数据包状态无效，请重新导入。";
        } else if (!ready) {
            reason = "播放器数据包更新后需重新打开简应用。";
        } else {
            reason = "";
        }

        Capability capability = new Capability(
                Protocol.MEDIA_PLAY,
                "player",
                versionCode,
                Protocol.MIN_VERSION,
                Protocol.MAX_VERSION,
                available,
                reason,
                Arrays.asList("content", "http", "https"),
                MEDIA_MIME_TYPES,
                false);
        registry.register(capability, new PlayerHandoffHandler(activity, capability, host));
    }

    private static long moduleVersionCode(Context context, String moduleId) {
        long value = ModuleDataStore.metadata(context, moduleId).optLong("versionCode", 0L);
        return value > 0L ? value : 0L;
    }

    private static final class PlayerHandoffHandler extends PersistentHandoffHandler {
        PlayerHandoffHandler(Activity activity, Capability capability, ModuleHost host) {
            super(
                    activity,
                    capability,
                    host,
                    PLAYER_HANDOFF_PREFERENCES,
                    "播放器界面可能已交接，等待消费者关闭后确认。",
                    "无法打开播放器界面，请检查文件读取授权后重试。");
        }

        @Override
        protected Intent createIntent(String taskId, Request request) {
            long positionMs = -1L;
            String position = request.parameters.get("positionMs");
            if (position != null) {
                positionMs = Long.parseLong(position);
                if (positionMs > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("Position exceeds player range");
                }
            }

            Uri uri = Uri.parse(request.input);
            Intent intent = viewIntent(
                    activity,
                    PlayerEntryActivity.class,
                    uri,
                    request.mimeType,
                    "媒体");
            intent.putExtra(EXTRA_TASK_ID, taskId);
            // Current PlayerEntryActivity consumes this internal key. E can remove
            // this compatibility extra after it reads TASK_ID directly.
            intent.putExtra(LEGACY_PLAYER_TASK_ID, taskId);
            if (position != null) {
                intent.putExtra(PLAYER_POSITION_MS, positionMs);
            }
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
