package cn.jianapp;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Only committed task outputs, with Android's caller-specific temporary read grant. */
public final class VideoConvertProvider extends ContentProvider {
    private VideoConversions tasks;
    @Override public boolean onCreate() { tasks = VideoConversions.get(getContext()); return true; }
    private String parse(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())
                || !(getContext().getPackageName() + ".video.outputs").equals(uri.getEncodedAuthority())
                || uri.getQuery() != null || uri.getFragment() != null || uri.getPathSegments().size() != 1)
            throw new IllegalArgumentException("Invalid conversion output");
        String id = uri.getPathSegments().get(0);
        if (!VideoConvertPolicy.validId(id) || !("/" + id).equals(uri.getEncodedPath()))
            throw new IllegalArgumentException("Invalid conversion output");
        return id;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Read-only output");
        tasks.awaitRecovery();
        return ParcelFileDescriptor.open(tasks.output(parse(uri)), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri uri) {
        String id = parse(uri);
        try { tasks.awaitRecovery(); tasks.output(id); return tasks.item(id).mime; } catch (FileNotFoundException e) { return null; }
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        String id = parse(uri);
        if (selection != null || args != null || sort != null) throw new IllegalArgumentException("Fixed output query");
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection.clone();
        for (String column : columns) if (!OpenableColumns.DISPLAY_NAME.equals(column) && !OpenableColumns.SIZE.equals(column))
            throw new IllegalArgumentException("Unsupported output column");
        try {
            tasks.awaitRecovery();
            File file = tasks.output(id); VideoConversions.Item item = tasks.item(id);
            MatrixCursor cursor = new MatrixCursor(columns, 1); Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) row[i] = OpenableColumns.SIZE.equals(columns[i]) ? file.length() : item.fileName;
            cursor.addRow(row); return cursor;
        } catch (FileNotFoundException e) { return null; }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException("Read-only output"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new SecurityException("Read-only output"); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException("Read-only output"); }
}
