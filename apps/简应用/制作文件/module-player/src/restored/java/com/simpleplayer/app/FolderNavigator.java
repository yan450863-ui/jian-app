package com.simpleplayer.app;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import java.io.File;

final class FolderNavigator {
    private FolderNavigator() {}
    /** A document URI may identify a file: the system picker resolves its parent. */
    static Uri initialDocument(Context context, Uri source) {
        if (Build.VERSION.SDK_INT < 26) return null;
        try {
            if (DocumentsContract.isDocumentUri(context, source)) return source;
            if ("media".equals(source.getAuthority())) {
                Uri document = MediaStore.getDocumentUri(context, source);
                if (document != null) return document;
            }
            if ("file".equals(source.getScheme()) && source.getPath() != null) {
                String path = new File(source.getPath()).getCanonicalPath();
                String primary = Environment.getExternalStorageDirectory().getCanonicalPath() + "/";
                if (path.startsWith(primary)) {
                    return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                            "primary:" + path.substring(primary.length()));
                }
                // Removable volumes expose /storage/<volume-id>/<relative path>.
                if (path.startsWith("/storage/")) {
                    String relative = path.substring("/storage/".length());
                    int slash = relative.indexOf('/');
                    if (slash > 0 && !"emulated".equals(relative.substring(0, slash)))
                        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                                relative.substring(0, slash) + ":" + relative.substring(slash + 1));
                }
            }
        } catch (Exception ignored) { /* A temporary sharing URI need not reveal a parent. */ }
        return null;
    }
    static Uri parentInTree(Context context, Uri tree, Uri source) {
        if(source==null || (tree.getPathSegments().isEmpty() || !"tree".equals(tree.getPathSegments().get(0))) || !java.util.Objects.equals(tree.getAuthority(),source.getAuthority())) return null;
        try {
            String root=DocumentsContract.getTreeDocumentId(tree), id=DocumentsContract.getDocumentId(source);
            if("com.android.externalstorage.documents".equals(tree.getAuthority())) {
                int slash=id.lastIndexOf('/');
                String parent=slash>=0?id.substring(0,slash):id.substring(0,id.indexOf(':')+1);
                if(parent.equals(root)||parent.startsWith(root.endsWith(":")?root:root+"/"))
                    return DocumentsContract.buildDocumentUriUsingTree(tree,parent);
            } else if(Build.VERSION.SDK_INT>=26) {
                DocumentsContract.Path path=DocumentsContract.findDocumentPath(context.getContentResolver(),
                        DocumentsContract.buildDocumentUriUsingTree(tree,id));
                if(path!=null && path.getPath().contains(root) && path.getPath().size()>=2)
                    return DocumentsContract.buildDocumentUriUsingTree(tree,path.getPath().get(path.getPath().size()-2));
            }
        } catch(Exception ignored) {}
        return null;
    }}
