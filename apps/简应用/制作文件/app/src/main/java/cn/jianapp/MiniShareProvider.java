// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/** One read grant addresses exactly one immutable program. Never expose its data directory. */
public final class MiniShareProvider extends ContentProvider {
    static Uri uri(Context context, MiniStore.Record record) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".mini.share")
                .appendPath(record.info.id).appendPath(record.hash).appendPath(filename(record)).build();
    }

    static String filename(MiniStore.Record record) { return record.info.id + "-v" + record.version + ".zip"; }

    static Intent share(Context context, MiniStore.Record record) {
        Uri uri = uri(context, record);
        Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(android.content.ClipData.newRawUri(filename(record), uri));
        return Intent.createChooser(send, "分享模块包");
    }

    @Override public boolean onCreate() { return true; }

    private MiniStore.Record lookup(Uri value) throws IOException {
        List<String> path = value.getPathSegments();
        if (path.size() != 3 || !PersonalModule.validId(path.get(0))) throw new FileNotFoundException();
        MiniStore.Record record = new MiniStore(getContext()).get(path.get(0));
        if (record == null || !record.available() || !uri(getContext(), record).equals(value))
            throw new FileNotFoundException();
        return record;
    }

    @Override public String getType(Uri uri) { return "application/zip"; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns, 1);
        try {
            MiniStore.Record record = lookup(uri);
            MatrixCursor.RowBuilder row = result.newRow();
            for (String column : columns) {
                if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(filename(record));
                else if (OpenableColumns.SIZE.equals(column)) row.add(record.file.length());
                else row.add(null);
            }
        } catch (IOException missing) { /* An update invalidates earlier grants. */ }
        return result;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("只允许读取程序包");
        try {
            MiniStore.Record record = lookup(uri);
            MiniStore.verify(record);
            return ParcelFileDescriptor.open(record.file, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException changed) { throw new FileNotFoundException("小应用已变化，请重新分享"); }
    }

    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
}
