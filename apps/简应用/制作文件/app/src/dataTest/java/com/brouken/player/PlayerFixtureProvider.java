package com.brouken.player;
import android.content.*;import android.net.Uri;import android.os.ParcelFileDescriptor;import android.database.*;import android.provider.OpenableColumns;import java.io.*;
/** Test APK only: two fixed, synthetic fixtures. */
public final class PlayerFixtureProvider extends ContentProvider {
 public boolean onCreate(){return true;}
 private String name(Uri u)throws FileNotFoundException{String n=u.getLastPathSegment();if(!"sample.mp4".equals(n)&&!"sample.srt".equals(n)&&!"landscape.mp4".equals(n))throw new FileNotFoundException();return n;}
 public String getType(Uri u){return u.toString().endsWith(".mp4")?"video/mp4":"application/x-subrip";}
 public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{if(!"r".equals(mode))throw new FileNotFoundException();String n=name(u);File f=new File(getContext().getCacheDir(),n);try(InputStream in=getContext().getAssets().open(n);OutputStream out=new FileOutputStream(f)){byte[] b=new byte[8192];int count;while((count=in.read(b))!=-1)out.write(b,0,count);}catch(IOException e){throw new FileNotFoundException(e.toString());}return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);}
 public Cursor query(Uri u,String[] projection,String selection,String[] args,String sort){try{String n=name(u);MatrixCursor c=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});c.addRow(new Object[]{n,null});return c;}catch(Exception e){return null;}}
 public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();} public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
