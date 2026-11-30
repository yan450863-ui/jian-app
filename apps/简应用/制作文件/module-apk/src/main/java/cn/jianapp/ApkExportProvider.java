// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Only atomically committed, complete APK exports; Android URI grants gate callers. */
public final class ApkExportProvider extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    private String id(Uri uri){if(!"content".equals(uri.getScheme())||!(getContext().getPackageName()+".apk.outputs").equals(uri.getEncodedAuthority())||uri.getQuery()!=null||uri.getFragment()!=null||uri.getPathSegments().size()!=1)throw new SecurityException();
        String id=uri.getPathSegments().get(0);if(!id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")||!("/"+id).equals(uri.getEncodedPath()))throw new SecurityException();return id;}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{if(!"r".equals(mode))throw new SecurityException("Read only");return ParcelFileDescriptor.open(ApkExportTasks.get(getContext()).output(id(uri)),ParcelFileDescriptor.MODE_READ_ONLY);}
    @Override public String getType(Uri uri){String id=id(uri);try{ApkExportTasks tasks=ApkExportTasks.get(getContext());tasks.output(id);return tasks.item(id).mime;}catch(FileNotFoundException gone){return null;}}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){if(selection!=null||args!=null||sort!=null)throw new IllegalArgumentException();
        String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;for(String c:cols)if(!OpenableColumns.DISPLAY_NAME.equals(c)&&!OpenableColumns.SIZE.equals(c))throw new IllegalArgumentException();
        String id=id(uri);try{ApkExportTasks tasks=ApkExportTasks.get(getContext());File file=tasks.output(id);ApkExportTasks.Item item=tasks.item(id);MatrixCursor cursor=new MatrixCursor(cols,1);Object[] row=new Object[cols.length];for(int i=0;i<cols.length;i++)row[i]=OpenableColumns.SIZE.equals(cols[i])?file.length():item.fileName;cursor.addRow(row);return cursor;}catch(FileNotFoundException gone){return null;}}
    @Override public Uri insert(Uri uri,ContentValues values){throw new SecurityException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new SecurityException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new SecurityException();}
}
