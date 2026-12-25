// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import cn.jianapp.MultiAppLinks;
import cn.jianapp.contract.Protocol;

/** Same-certificate read-only discovery. Never grants, renews, queues, launches, or changes state. */
public final class MultiAppProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (getContext().getPackageManager().checkSignatures(android.os.Process.myUid(), uid) != PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("Same signature required");
        if (!"status".equals(method) || arg != null || extras != null) throw new IllegalArgumentException("Use status without arguments");
        Bundle result = new Bundle();
        result.putInt("schemaVersion", 1);
        result.putBoolean("enabled", MultiAppLinks.enabled(getContext()));
        result.putString("packageName", getContext().getPackageName());
        try {
            result.putString("versionName", getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName);
            String name = getCallingPackage();
            if (name != null && uid != android.os.Process.myUid()) {
                AutomationCaller caller = AutomationCaller.forStatus(getContext(), name);
                if (caller.uid != uid) throw new SecurityException();
                AutomationAccess access = new AutomationAccess(getContext());
                long expiry = access.expiresAt(caller, Protocol.DOWNLOAD_PUBLIC_ATTACHMENT);
                result.putBoolean("publicAttachmentAuthorized", expiry > 0);
                result.putLong("publicAttachmentExpiresAt", expiry);
                result.putBoolean("publicAttachmentConfirmationRequired", expiry == 0 || !access.fullAccess(caller, Protocol.DOWNLOAD_PUBLIC_ATTACHMENT));
            }
            result.putString("code", "OK");
        } catch (SecurityException denied) { throw denied; }
        catch (Exception failure) { result.putString("code", "STATE_UNAVAILABLE"); }
        return result;
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) { throw new SecurityException("Read-only status call"); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new SecurityException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException(); }
}
