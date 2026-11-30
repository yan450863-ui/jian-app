package cn.jianapp.ecosystem;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Process;

import cn.jianapp.contract.CallerIdentity;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.ResourceSet;
import android.provider.DocumentsContract;

final class UriAccessPolicy {
    private UriAccessPolicy() {}

    static boolean mayUseResources(Context context, ResourceSet resources) {
        int read = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        try {
            Uri sourceTree = resources.sourceTree == null ? null : Uri.parse(resources.sourceTree);
            if (sourceTree != null && (!DocumentsContract.isTreeUri(sourceTree) || !hostHas(context, sourceTree, read))) return false;
            for (String value : resources.sources) {
                Uri source = Uri.parse(value);
                if (!hostHas(context, source, read)) {
                    if (sourceTree == null || !sourceTree.getAuthority().equals(source.getAuthority())) return false;
                    Uri scoped = DocumentsContract.buildDocumentUriUsingTree(sourceTree, DocumentsContract.getDocumentId(source));
                    if (!hostHas(context, scoped, read)) return false;
                }
            }
            if (resources.targetTree == null) return true;
            Uri target = Uri.parse(resources.targetTree);
            return DocumentsContract.isTreeUri(target) && hostHas(context, target, read | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (RuntimeException invalid) { return false; }
    }
    static boolean callerMayUseResources(Context context, CallerIdentity caller, ResourceSet resources) {
        if (!mayUseResources(context, resources) || resources.sourceTree != null) return false;
        for (String source : resources.sources) if (!hasAccess(context, Uri.parse(source), caller.uid, Intent.FLAG_GRANT_READ_URI_PERMISSION)) return false;
        return resources.targetTree == null || hasAccess(context, Uri.parse(resources.targetTree), caller.uid,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    }

    private static boolean hostHas(Context context, Uri uri, int flags) {
        return hasAccess(context, uri, Process.myUid(), flags);
    }
    static boolean hasAccess(Context context, Uri uri, int uid, int flags) {
        // A provider's own UID has access without an explicit UriGrant record. Verify via PackageManager, not caller claims.
        android.content.pm.ProviderInfo provider = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
        if (provider != null && provider.applicationInfo != null && provider.applicationInfo.uid == uid) return true;
        return context.checkUriPermission(uri, -1, uid, flags) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean mayRead(Context context, CallerIdentity caller, Request request) {
        if (request.input == null || !request.input.startsWith("content:")) return true;
        Uri uri = Uri.parse(request.input);
        // Prevent confused-deputy reads of host-private providers by checking BOTH identities.
        return hasAccess(context, uri, caller.uid, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                && hasAccess(context, uri, Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
}
