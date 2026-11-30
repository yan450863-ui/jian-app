package com.simpleplayer.app;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import androidx.documentfile.provider.DocumentFile;
import java.io.*;
import java.security.MessageDigest;
import java.util.Arrays;

final class FileOperations {
    private FileOperations() {}
    static boolean nameExists(Context context, Uri directory, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory));
        try (android.database.Cursor cursor = context.getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor == null) throw new IllegalStateException("无法检查目标文件名。");
            while (cursor.moveToNext()) if (name.equals(cursor.getString(0))) return true;
        }
        return false;
    }
    static Uri rename(Context context, DocumentFile file, String name) throws IOException {
        name = name.trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.contains("/") || name.indexOf(92) >= 0)
            throw new IOException("文件名不能为空，也不能包含斜杠。");
        Uri renamed = DocumentsContract.renameDocument(context.getContentResolver(), file.getUri(), name);
        if (renamed == null) throw new IOException("文件提供方未完成重命名。");
        return renamed;
    }
    static final class MoveResult {
        final Uri uri;
        final boolean originalRemoved;
        MoveResult(Uri uri, boolean removed) { this.uri = uri; this.originalRemoved = removed; }
    }
    static MoveResult move(Context context, DocumentFile source, DocumentFile parent, DocumentFile destination) throws Exception {
        String name = source.getName();
        if (name == null) throw new IOException("无法读取文件名。");
        if (destination.findFile(name) != null) throw new IOException("目标目录已有同名文件，请先重命名；不会覆盖原文件。");
        if (source.isDirectory()) throw new IOException("当前版本支持移动文件，暂不移动整个文件夹。");
        long flags = 0;
        try (android.database.Cursor cursor = context.getContentResolver().query(source.getUri(),
                new String[]{DocumentsContract.Document.COLUMN_FLAGS}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) flags = cursor.getLong(0);
        }
        if (Build.VERSION.SDK_INT >= 24 && source.getUri().getAuthority().equals(destination.getUri().getAuthority())
                && (flags & DocumentsContract.Document.FLAG_SUPPORTS_MOVE) != 0) {
            Uri moved = DocumentsContract.moveDocument(context.getContentResolver(), source.getUri(), parent.getUri(), destination.getUri());
            if (moved == null) throw new IOException("文件提供方未确认移动成功，请检查目录。");
            return new MoveResult(DocumentsContract.buildDocumentUriUsingTree(destination.getUri(), DocumentsContract.getDocumentId(moved)), true);
        }
        DocumentFile copy = destination.createFile(source.getType() == null ? "application/octet-stream" : source.getType(), name);
        if (copy == null) throw new IOException("无法在目标目录创建文件。");
        // Verify the new file before removing the source. Never overwrite an existing destination.
        boolean verified = false;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = context.getContentResolver().openInputStream(source.getUri());
                 OutputStream out = context.getContentResolver().openOutputStream(copy.getUri(), "w")) {
                if (in == null || out == null) throw new IOException("无法读取或写入文件。");
                byte[] buffer = new byte[128 * 1024]; int count;
                while ((count = in.read(buffer)) != -1) { out.write(buffer, 0, count); digest.update(buffer, 0, count); }
                out.flush();
            }
            byte[] originalHash = digest.digest();
            digest.reset();
            try (InputStream in = context.getContentResolver().openInputStream(copy.getUri())) {
                if (in == null) throw new IOException("无法核对目标文件。");
                byte[] buffer = new byte[128 * 1024]; int count;
                while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            if (!Arrays.equals(originalHash, digest.digest())) throw new IOException("复制校验失败，原文件已保留。");
            verified = true;
            boolean removed;
            try { removed = source.delete(); } catch (RuntimeException e) { removed = false; }
            return new MoveResult(copy.getUri(), removed);
        } finally {
            if (!verified) { try { copy.delete(); } catch (RuntimeException ignored) {} }
        }
    }
}


