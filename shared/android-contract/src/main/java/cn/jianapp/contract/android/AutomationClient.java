// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.app.Activity;
import android.content.Context;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Build;
import cn.jianapp.contract.AutomationProtocol;
import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.RequestValidator;
import java.util.Collections;
import java.util.Map;

/** Explicit Activity-result client. The user confirms access in the host; no shared signing key. */
public final class AutomationClient {
    private AutomationClient() {}

    public static void launch(Activity activity, Intent request, int requestCode, byte[] trustedHostCertificate) throws Exception {
        AutomationCodec.decode(request);
        verifyGateway(activity, trustedHostCertificate);
        activity.startActivityForResult(request, requestCode);
    }

    /** Checks the trusted host and user-authorization endpoint without opening a screen. */
    public static void verifyGateway(Context context, byte[] trustedHostCertificate) throws Exception {
        verifyHost(context, trustedHostCertificate);
        android.content.pm.PackageManager pm = context.getPackageManager();
        ActivityInfo endpoint = pm.getActivityInfo(new ComponentName(Protocol.HOST_PACKAGE, AutomationProtocol.COMPONENT), 0);
        if (!endpoint.exported || !endpoint.enabled || endpoint.applicationInfo == null || !endpoint.applicationInfo.enabled
                || (endpoint.permission != null && !endpoint.permission.isEmpty())) {
            throw new SecurityException("Host endpoint unavailable");
        }
    }

    static void verifyHost(Context context, byte[] trustedHostCertificate) throws Exception {
        // External automation must pin the expected host, not trust an arbitrary app with its package name.
        if (trustedHostCertificate == null || trustedHostCertificate.length != 32) throw new SecurityException("Host certificate required");
        android.content.pm.PackageManager pm = context.getPackageManager();
        boolean trusted;
        if (Build.VERSION.SDK_INT >= 28) trusted = pm.hasSigningCertificate(Protocol.HOST_PACKAGE, trustedHostCertificate,
                android.content.pm.PackageManager.CERT_INPUT_SHA256);
        else {
            @SuppressWarnings("deprecation") android.content.pm.Signature[] signatures =
                    pm.getPackageInfo(Protocol.HOST_PACKAGE, android.content.pm.PackageManager.GET_SIGNATURES).signatures;
            trusted = false;
            if (signatures != null) for (android.content.pm.Signature signature : signatures) {
                if (java.security.MessageDigest.isEqual(trustedHostCertificate,
                        java.security.MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()))) trusted = true;
            }
        }
        if (!trusted) throw new SecurityException("Host signature mismatch");
    }

    public static Map<String, Object> decodeResult(Intent intent, String requestId) {
        if (intent == null || intent.getExtras() == null || intent.getExtras().size() != 1
                || !(intent.getExtras().get(AutomationProtocol.RESPONSE_JSON) instanceof String)) throw new IllegalArgumentException("Missing response");
        Map<String, Object> result = AutomationCodec.parseObject(intent.getStringExtra(AutomationProtocol.RESPONSE_JSON),
                AutomationProtocol.MAX_RESPONSE_CHARS);
        validateEnvelope(result, requestId);
        String output = null;
        if (result.get("task") instanceof Map<?, ?>) {
            Object fields = ((Map<?, ?>) result.get("task")).get("result");
            if (fields instanceof Map<?, ?> && ((Map<?, ?>) fields).containsKey("uri")) {
                Object value = ((Map<?, ?>) fields).get("uri");
                if (!(value instanceof String) || !RequestValidator.validResult(Collections.singletonMap("uri", (String) value))) {
                    throw new IllegalArgumentException("Invalid output URI");
                }
                output = (String) value;
            }
        }
        int flags = intent.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (output == null) {
            if (flags != 0 || intent.getData() != null || intent.getClipData() != null) throw new IllegalArgumentException("Unexpected URI grant");
        } else {
            ClipData clip = intent.getClipData();
            if (flags != Intent.FLAG_GRANT_READ_URI_PERMISSION || !Uri.parse(output).equals(intent.getData())
                    || clip == null || clip.getItemCount() != 1 || !Uri.parse(output).equals(clip.getItemAt(0).getUri())
                    || clip.getItemAt(0).getText() != null || clip.getItemAt(0).getIntent() != null
                    || clip.getItemAt(0).getHtmlText() != null) throw new IllegalArgumentException("Output grant mismatch");
        }
        return result;
    }

    static void validateEnvelope(Map<String, Object> result, String requestId) {
        if (!Long.valueOf(1).equals(result.get("version")) || !requestId.equals(result.get("requestId"))
                || !(result.get("code") instanceof String)) throw new IllegalArgumentException("Response correlation mismatch");
    }
}
