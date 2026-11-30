package cn.jianapp.ecosystem;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.UUID;

/** Read-only provider for private staged inputs. The manifest owns its authority/export flags. */
public final class TaskInputProvider extends ContentProvider {
    private TaskInputStore store;

    @Override
    public boolean onCreate() {
        store = new TaskInputStore(getContext());
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        if (selection != null || selectionArgs != null || sortOrder != null) {
            throw new IllegalArgumentException("Task input query is fixed");
        }
        String taskId = parseUri(uri);
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
                : projection.clone();
        for (String column : columns) {
            if (!OpenableColumns.DISPLAY_NAME.equals(column)
                    && !OpenableColumns.SIZE.equals(column)) {
                throw new IllegalArgumentException("Unsupported task input column");
            }
        }
        synchronized (TaskInputStore.FILE_LOCK) {
            File file = store.resolve(taskId);
            if (file == null) return null;
            MatrixCursor cursor = new MatrixCursor(columns, 1);
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                row[i] = OpenableColumns.DISPLAY_NAME.equals(columns[i])
                        ? store.displayName(taskId) : file.length();
            }
            cursor.addRow(row);
            return cursor;
        }
    }

    @Override
    public String getType(Uri uri) {
        String taskId = parseUri(uri);
        synchronized (TaskInputStore.FILE_LOCK) {
            return store.resolve(taskId) == null ? null : store.mimeType(taskId);
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Task inputs are read-only");
        String taskId = parseUri(uri);
        synchronized (TaskInputStore.FILE_LOCK) {
            File file = store.resolve(taskId);
            if (file == null) throw new FileNotFoundException("Task input unavailable");
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new SecurityException("Task inputs are read-only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new SecurityException("Task inputs are read-only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new SecurityException("Task inputs are read-only");
    }

    private static String parseUri(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())
                || !TaskInputStore.AUTHORITY.equals(uri.getAuthority())
                || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPathSegments().size() != 1) {
            throw new IllegalArgumentException("Invalid task input URI");
        }
        String taskId = uri.getPathSegments().get(0);
        if (!taskId.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                || !UUID.fromString(taskId).toString().equals(taskId)
                || !("/" + taskId).equals(uri.getEncodedPath())) {
            throw new IllegalArgumentException("Invalid task input id");
        }
        return taskId;
    }
}
