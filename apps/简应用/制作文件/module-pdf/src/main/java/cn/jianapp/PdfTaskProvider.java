// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public final class PdfTaskProvider extends ContentProvider {
    public boolean onCreate(){return true;}
    private String id(Uri uri){if(!"content".equals(uri.getScheme())||!(getContext().getPackageName()+".pdf.tasks").equals(uri.getEncodedAuthority())||uri.getQuery()!=null||uri.getFragment()!=null||uri.getPathSegments().size()!=1)throw new SecurityException();String id=uri.getPathSegments().get(0);if(!PdfTaskStore.validId(id)||!("/"+id).equals(uri.getEncodedPath()))throw new SecurityException();return id;}
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{if(!"r".equals(mode))throw new SecurityException("Read only");return ParcelFileDescriptor.open(PdfTasks.get(getContext()).output(id(uri)),ParcelFileDescriptor.MODE_READ_ONLY);}
    public String getType(Uri uri){id(uri);return "application/pdf";}
    public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){if(selection!=null||args!=null||sort!=null)throw new IllegalArgumentException();String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;for(String c:cols)if(!OpenableColumns.DISPLAY_NAME.equals(c)&&!OpenableColumns.SIZE.equals(c))throw new IllegalArgumentException();try{File file=PdfTasks.get(getContext()).output(id(uri));MatrixCursor cursor=new MatrixCursor(cols,1);Object[] row=new Object[cols.length];for(int i=0;i<cols.length;i++)row[i]=OpenableColumns.SIZE.equals(cols[i])?file.length():"转换结果.pdf";cursor.addRow(row);return cursor;}catch(FileNotFoundException missing){return null;}}
    public Uri insert(Uri u,ContentValues v){throw new SecurityException();}public int update(Uri u,ContentValues v,String s,String[] a){throw new SecurityException();}public int delete(Uri u,String s,String[] a){throw new SecurityException();}
}
