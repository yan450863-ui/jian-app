package cn.jianapp.downloader;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.List;

/** Read-only result grant. Never accepts a filesystem path or exposes partial files. */
public final class DownloadProvider extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    private String id(Uri uri) throws FileNotFoundException {
        List<String> p=uri.getPathSegments();
        if(p.size()!=2||!"result".equals(p.get(1))||!p.get(0).matches("[a-f0-9-]{36}"))throw new FileNotFoundException();
        return p.get(0);
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException {
        if(!"r".equals(mode))throw new FileNotFoundException("只允许读取下载结果");
        try{return Downloads.get(getContext()).openResultDescriptor(id(uri));}
        catch(IOException | SecurityException e){throw new FileNotFoundException("下载结果不可用");}
    }
    @Override public String getType(Uri uri){try{return Downloads.get(getContext()).resultMime(id(uri));}catch(IOException e){return "application/octet-stream";}}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
        String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(cols);
        try{Downloads d=Downloads.get(getContext());String id=id(uri);long size=d.resultSize(id);Object[] row=new Object[cols.length];
            for(int i=0;i<cols.length;i++){if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))row[i]=d.resultName(id);else if(OpenableColumns.SIZE.equals(cols[i]))row[i]=size;}cursor.addRow(row);
        }catch(IOException ignored){}return cursor;
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
}
