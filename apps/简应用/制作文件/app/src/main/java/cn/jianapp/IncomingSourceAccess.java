package cn.jianapp;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.system.*;
import java.io.*;

/** Resolves only a real opened public file, or a direct child matched by device/inode. No URI path guessing. */
final class IncomingSourceAccess {
    static boolean same(StructStat a,StructStat b){return OsConstants.S_ISREG(a.st_mode)&&OsConstants.S_ISREG(b.st_mode)&&a.st_dev==b.st_dev&&a.st_ino==b.st_ino;}
    static StructStat stat(Context c,Uri uri)throws Exception{
        try(ParcelFileDescriptor fd=c.getContentResolver().openFileDescriptor(uri,"r")){if(fd==null)throw new IOException();return Os.fstat(fd.getFileDescriptor());}
    }
    static File publicFile(Context c,Uri uri){
        try(ParcelFileDescriptor fd=c.getContentResolver().openFileDescriptor(uri,"r")){
            if(fd==null)return null;StructStat opened=Os.fstat(fd.getFileDescriptor());
            if(!OsConstants.S_ISREG(opened.st_mode))return null;
            String raw=Os.readlink("/proc/self/fd/"+fd.getFd());
            File f=new File(raw).getCanonicalFile(),root=Environment.getExternalStorageDirectory().getCanonicalFile();
            String path=f.getPath(),prefix=root.getPath()+"/";
            if(!path.startsWith(prefix)||!PhoneDirectories.publicFile(f))return null;
            // Public primary storage only; another app's private directory or a deleted fd is never a path hint.
            if(!same(opened,Os.stat(path))||!f.isFile())return null;
            return f;
        }catch(Exception unavailable){return null;}
    }
    static boolean allFiles(){return Build.VERSION.SDK_INT>=30&&Environment.isExternalStorageManager();}
    static boolean deletable(Context c,Uri source){
        try{
            if("file".equals(source.getScheme()))return allFiles()&&publicFile(c,source)!=null;
            if(!DocumentsContract.isDocumentUri(c,source)||c.checkUriPermission(source,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=PackageManager.PERMISSION_GRANTED)return false;
            try(Cursor row=c.getContentResolver().query(source,new String[]{DocumentsContract.Document.COLUMN_FLAGS},null,null,null)){
                return row!=null&&row.moveToFirst()&&(row.getLong(0)&DocumentsContract.Document.FLAG_SUPPORTS_DELETE)!=0;
            }
        }catch(Exception unavailable){return false;}
    }
    static Uri matchInFolder(Context c,Uri original,Uri tree)throws Exception{
        StructStat expected=stat(c,original);if(!OsConstants.S_ISREG(expected.st_mode))throw new IOException("来源未公开可核验文件身份");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));Uri match=null;int count=0;
        try(Cursor rows=c.getContentResolver().query(children,new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null)){
            if(rows==null)throw new IOException();while(rows.moveToNext()){
                if(++count>2000)throw new IOException("目录过大");if(DocumentsContract.Document.MIME_TYPE_DIR.equals(rows.getString(1)))continue;
                Uri candidate=DocumentsContract.buildDocumentUriUsingTree(tree,rows.getString(0));
                boolean equal;try{equal=same(expected,stat(c,candidate));}catch(Exception unreadable){continue;}
                if(equal){if(match!=null)throw new IOException("存在多个同一文件入口");match=candidate;}
            }
        }
        if(match==null)throw new IOException("所选目录中没有核验到原文件");return match;
    }
    static Uri folderHint(File file){
        String root=Environment.getExternalStorageDirectory().getAbsolutePath();
        String relative=file.getParent().substring(root.length());if(relative.startsWith("/"))relative=relative.substring(1);
        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:"+relative);
    }
}
