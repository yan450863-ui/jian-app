package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Process;

import cn.jianapp.contract.CallerIdentity;
import cn.jianapp.contract.Protocol;

/** Android's manifest permission is the primary boundary; extras/referrer never supply identity. */
final class CallerVerifier {
    private CallerVerifier() {}

    static CallerIdentity verify(Activity gateway) throws PackageManager.NameNotFoundException {
        PackageManager packages = gateway.getPackageManager();
        String host = gateway.getPackageName();
        if (!Protocol.HOST_PACKAGE.equals(host)) throw new SecurityException("Wrong host");
        PermissionInfo permission = packages.getPermissionInfo(Protocol.PERMISSION, 0);
        if (!host.equals(permission.packageName)
                || (permission.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) != PermissionInfo.PROTECTION_SIGNATURE) {
            throw new SecurityException("Gateway requires a host-owned signature permission");
        }
        ActivityInfo endpoint = packages.getActivityInfo(gateway.getComponentName(), 0);
        if (!endpoint.exported || !Protocol.PERMISSION.equals(endpoint.permission)) {
            throw new SecurityException("Gateway manifest is not protected");
        }
        String caller = gateway.getCallingPackage();
        ComponentName activity = gateway.getCallingActivity();
        if (caller == null || activity == null || !caller.equals(activity.getPackageName())) {
            throw new SecurityException("A result caller is required");
        }
        int uid = packages.getPackageUid(caller, 0);
        ActivityInfo callerInfo = packages.getActivityInfo(activity, 0);
        if (callerInfo.applicationInfo.uid != uid
                || packages.checkSignatures(Process.myUid(), uid) != PackageManager.SIGNATURE_MATCH
                || packages.checkPermission(Protocol.PERMISSION, caller) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("Caller is not authorized");
        }
        return new CallerIdentity(caller, uid);
    }
}
