// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import cn.jianapp.contract.AutomationGrant;
import cn.jianapp.contract.CallerIdentity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Identity comes exclusively from the Activity result caller and PackageManager. */
final class AutomationCaller {
    final String packageName, label, fingerprint;
    final int uid;

    private AutomationCaller(String name, String label, String fingerprint, int uid) {
        packageName = name; this.label = label; this.fingerprint = fingerprint; this.uid = uid;
    }

    static AutomationCaller verify(Activity activity) throws Exception {
        String name = activity.getCallingPackage();
        ComponentName component = activity.getCallingActivity();
        if (name == null || component == null || !name.equals(component.getPackageName())) throw new SecurityException();
        AutomationCaller caller = installed(activity, name);
        if (activity.getPackageManager().getActivityInfo(component, 0).applicationInfo.uid != caller.uid) throw new SecurityException();
        return caller;
    }

    static AutomationCaller installed(Context context, String name) throws Exception {
        return installed(context, name, true);
    }

    // Status probes need the installation identity only. Avoid loading another APK's resources.
    static AutomationCaller forStatus(Context context, String name) throws Exception {
        return installed(context, name, false);
    }

    @SuppressWarnings("deprecation")
    private static AutomationCaller installed(Context context, String name, boolean readLabel) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo info = pm.getPackageInfo(name, Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
        if (info.applicationInfo == null || !info.applicationInfo.enabled) throw new SecurityException();
        Signature[] signatures = Build.VERSION.SDK_INT >= 28
                ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
        if (signatures == null || signatures.length == 0) throw new SecurityException();
        List<String> certs = new ArrayList<>();
        for (Signature signature : signatures) certs.add(hex(MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())));
        Collections.sort(certs);
        // Bind to this installation as well, so uninstall/reinstall cannot inherit old task ownership.
        String identity = String.join(":", certs) + ":" + info.firstInstallTime;
        String fingerprint = hex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
        String label = readLabel ? pm.getApplicationLabel(info.applicationInfo).toString() : name;
        label = label.replaceAll("[\\p{Cc}\\p{Cf}]", "");
        if (label.length() > 80) label = label.substring(0, 80);
        return new AutomationCaller(name, label, fingerprint, info.applicationInfo.uid);
    }

    boolean same(AutomationCaller other) {
        return other != null && uid == other.uid && packageName.equals(other.packageName) && fingerprint.equals(other.fingerprint);
    }
    CallerIdentity taskOwner() { return AutomationGrant.taskOwner(packageName, uid, fingerprint); }
    CallerIdentity uriOwner() { return new CallerIdentity(packageName, uid); }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte value : bytes) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }
}
