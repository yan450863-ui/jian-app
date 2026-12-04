package cn.jianapp.contract.android;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Bundle;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

/** Explicit, same-certificate model handoff. The provider owns user consent and execution. */
public final class EcosystemModelClient {
    private static final String PACKAGE = "io.github.jackwener.dsh.linux.standalone";
    private static final String PERMISSION = PACKAGE + ".permission.JIAN_MODEL_BRIDGE";
    private static final String ACTION = "cn.jian.ecosystem.MODEL_COMPLETE";
    private static final ComponentName ENDPOINT = new ComponentName(PACKAGE,
            "io.github.jackwener.dsh.core.ecosystem.ModelBridgeActivity");
    private static final Set<String> FAILURES = Set.of("DENIED", "BUSY", "BAD_ARGS", "PERMISSION",
            "MODEL_UNAVAILABLE", "TIMEOUT", "INTERNAL");
    public static final int MAX_INPUT_BYTES = 8192;

    private EcosystemModelClient() { }

    public static boolean isAvailable(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            ActivityInfo endpoint = pm.getActivityInfo(ENDPOINT, 0);
            PermissionInfo permission = pm.getPermissionInfo(PERMISSION, 0);
            return endpoint.exported && endpoint.enabled && endpoint.applicationInfo != null && endpoint.applicationInfo.enabled
                    && PERMISSION.equals(endpoint.permission) && PACKAGE.equals(permission.packageName)
                    && (permission.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_SIGNATURE
                    && pm.checkSignatures(context.getPackageName(), PACKAGE) == PackageManager.SIGNATURE_MATCH
                    && pm.checkPermission(PERMISSION, context.getPackageName()) == PackageManager.PERMISSION_GRANTED;
        } catch (PackageManager.NameNotFoundException | SecurityException failure) {
            return false;
        }
    }

    public static boolean validInput(String text) {
        return text != null && text.length() <= MAX_INPUT_BYTES && !text.codePoints().allMatch(Character::isWhitespace)
                && text.getBytes(StandardCharsets.UTF_8).length <= MAX_INPUT_BYTES;
    }

    public static void launch(Activity activity, int activityRequest, UUID requestId, String text) {
        if (requestId == null || !validInput(text)) throw new IllegalArgumentException("Invalid model request");
        if (activity.isFinishing() || activity.isDestroyed() || !isAvailable(activity)) {
            throw new SecurityException("Model bridge unavailable");
        }
        activity.startActivityForResult(new Intent(ACTION).setComponent(ENDPOINT)
                .putExtra("protocolVersion", 2).putExtra("requestId", requestId.toString())
                .putExtra("text", text), activityRequest);
    }

    public static final class Reply {
        public final String status, text;
        public final Long inputTokens, outputTokens;
        private Reply(String status, String text, Long inputTokens, Long outputTokens) {
            this.status = status; this.text = text; this.inputTokens = inputTokens; this.outputTokens = outputTokens;
        }
    }

    /** Null means no verifiable result; the caller must not submit again automatically. */
    @SuppressWarnings("deprecation")
    public static Reply decode(int resultCode, Intent intent, String expectedId) {
        try {
            if (expectedId == null || intent == null || intent.getData() != null || intent.getClipData() != null) return null;
            Bundle data = intent.getExtras();
            if (data == null || !expectedId.equals(data.get("requestId")) || !(data.get("status") instanceof String)) return null;
            String status = (String) data.get("status");
            if (resultCode == Activity.RESULT_CANCELED) {
                return data.size() == 2 && FAILURES.contains(status) ? new Reply(status, null, null, null) : null;
            }
            if (resultCode != Activity.RESULT_OK || !"OK".equals(status)
                    || !Set.of("requestId", "status", "text", "inputTokens", "outputTokens").containsAll(data.keySet())
                    || !(data.get("text") instanceof String)) return null;
            String text = (String) data.get("text");
            if (text.length() > 65536 || text.getBytes(StandardCharsets.UTF_8).length > 65536
                    || text.codePoints().allMatch(Character::isWhitespace)) return null;
            return new Reply(status, text, tokenCount(data, "inputTokens"), tokenCount(data, "outputTokens"));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static Long tokenCount(Bundle data, String key) {
        if (!data.containsKey(key)) return null;
        Object value = data.get(key);
        if (!(value instanceof Long) || (Long) value < 0) throw new IllegalArgumentException("Invalid token count");
        return (Long) value;
    }
}
