package com.simpleplayer.app;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** Internal Activity envelope; public ecosystem parameters remain defined by the frozen contract. */
public final class PlayerInput {
    public static final String EXTRA_TASK_ID = "cn.jianapp.ecosystem.TASK_ID";
    public static final String EXTRA_POSITION_MS = "positionMs";
    private PlayerInput() {}
    public static Intent create(Context context, Uri uri, String mime) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri, context, PlayerActivity.class).setDataAndType(uri, mime);
        if (uri != null && "content".equalsIgnoreCase(uri.getScheme())) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("媒体", uri));
        }
        validate(intent);
        return intent;
    }
    public static String taskId(Intent intent) {
        Bundle extras = intent.getExtras();
        Object value = extras == null ? null : extras.get(EXTRA_TASK_ID);
        Object legacy = extras == null ? null : extras.get("taskId");
        if (value != null && legacy != null && !value.equals(legacy)) throw new IllegalArgumentException("播放任务标识不一致。");
        if (value == null) value=legacy;
        if (value == null) return null;
        if (!(value instanceof String) || !((String) value).matches("[A-Za-z0-9._-]{1,128}"))
            throw new IllegalArgumentException("播放任务标识无效。");
        return (String) value;
    }
    public static int positionMs(Intent intent) {
        Bundle extras = intent.getExtras();
        Object value = extras == null ? null : extras.get(EXTRA_POSITION_MS);
        if (value != null && !(value instanceof String) && !(value instanceof Long) && !(value instanceof Integer))
            throw new IllegalArgumentException("起始位置类型无效。");
        return PlayerInputRules.position(value == null ? null : value.toString());
    }
    public static void validate(Intent intent) {
        Uri uri = SourceLocation.receivedUri(intent);
        PlayerInputRules.uri(uri == null ? null : uri.toString(), taskId(intent) == null);
        PlayerInputRules.mime(intent.getType());
        positionMs(intent);
    }
}
