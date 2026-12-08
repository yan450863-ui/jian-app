package cn.jianapp;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.*;
import java.io.*;

/** Verified copy then explicitly permitted source deletion. Never deletes an opaque content URI. */
final class IncomingVerifiedMove implements IncomingTransfer.MoveFiles {
    private final Context context;
    private final Uri source,parentTree;
    private final IncomingDocumentTransfer copy;
    private final StructStat before;
    private final File publicFile;
    private final String name;
    private boolean unlinkedSource;
    IncomingVerifiedMove(Context c,Uri source,Uri sourceTree,Uri target,String mime,String unique)throws Exception{
        context=c;this.source=source;parentTree=sourceTree;
        if(!IncomingSourceAccess.deletable(c,source))throw new IOException("来源没有删除授权");
        before=IncomingSourceAccess.stat(c,source);
        if(!OsConstants.S_ISREG(before.st_mode))throw new IOException("来源不能稳定核验，保留原文件");
        publicFile="file".equals(source.getScheme())?IncomingSourceAccess.publicFile(c,source):null;
        if(parentTree!=null&&parentTree.getAuthority().equals(target.getAuthority())
                &&DocumentsContract.getTreeDocumentId(parentTree).equals(DocumentsContract.getTreeDocumentId(target)))throw new IOException("来源和目标为同一目录");
        if(publicFile!=null&&"com.android.externalstorage.documents".equals(target.getAuthority())
                &&DocumentsContract.getDocumentId(IncomingSourceAccess.folderHint(publicFile)).equals(DocumentsContract.getTreeDocumentId(target)))throw new IOException("来源和目标为同一目录");
        name=documentName();validateSource();
        copy=new IncomingDocumentTransfer(c,source,target,mime,unique);
    }
    private String documentName()throws Exception{
        if(publicFile!=null)return publicFile.getName();
        try(Cursor row=context.getContentResolver().query(source,new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){
            if(row==null||!row.moveToFirst())throw new IOException("来源失效");return row.getString(0);
        }
    }
    public void validateSource()throws Exception{
        if(!IncomingSourceAccess.deletable(context,source))throw new IOException("授权已改变");
        StructStat now=IncomingSourceAccess.stat(context,source);
        if(!IncomingSourceAccess.same(before,now)||before.st_size!=now.st_size||before.st_mtime!=now.st_mtime||before.st_ctime!=now.st_ctime)throw new IOException("来源已改变");
        if(publicFile!=null){File resolved=IncomingSourceAccess.publicFile(context,source);if(!publicFile.equals(resolved))throw new IOException("路径已改变");}
        else {
            if(parentTree!=null&&!IncomingDocumentMove.sourceInParent(context,source,parentTree).equals(source))throw new IOException("来源目录已改变");
            if(!name.equals(documentName()))throw new IOException("来源名称已改变");
        }
    }
    public void deleteSource()throws Exception{
        validateSource();
        if(publicFile!=null){if(!publicFile.delete())throw new IOException("删除未确认");}
        else if(parentTree==null){
            // DocumentsProvider revokes a single-document grant after deletion. Keep a
            // descriptor only during commit so unlink can be verified without that grant.
            try(ParcelFileDescriptor held=context.getContentResolver().openFileDescriptor(source,"r")){
                if(held==null)throw new IOException("来源无法核验");
                StructStat opened=Os.fstat(held.getFileDescriptor());
                if(!IncomingSourceAccess.same(before,opened))throw new IOException("来源已改变");
                validateSource();
                if(!DocumentsContract.deleteDocument(context.getContentResolver(),source))throw new IOException("删除未确认");
                StructStat after=Os.fstat(held.getFileDescriptor());
                unlinkedSource=IncomingSourceAccess.same(before,after)&&after.st_nlink==0;
            }
        }else if(!DocumentsContract.deleteDocument(context.getContentResolver(),source))throw new IOException("删除未确认");
    }
    public boolean sourceAbsent()throws Exception{
        if(unlinkedSource)return true;
        if(publicFile!=null)return !java.nio.file.Files.exists(publicFile.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if(parentTree==null){
            try(ParcelFileDescriptor remaining=context.getContentResolver().openFileDescriptor(source,"r")){
                if(remaining==null)throw new IOException("来源删除结果未确认");
                return false;
            }catch(FileNotFoundException absent){return true;}
        }
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(parentTree,DocumentsContract.getTreeDocumentId(parentTree));
        try(Cursor rows=context.getContentResolver().query(children,new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID},null,null,null)){
            if(rows==null)throw new IOException();int count=0;while(rows.moveToNext()){if(++count>2000)throw new IOException();if(DocumentsContract.getDocumentId(source).equals(rows.getString(0)))return false;}return true;
        }
    }
    public boolean sameFile()throws Exception{return copy.sameFile();}
    public InputStream source()throws Exception{validateSource();return copy.source();}
    public long expectedSourceLength(){return before.st_size;}
    public OutputStream freshTarget()throws Exception{return copy.freshTarget();}
    public InputStream target()throws Exception{return copy.target();}
    Uri destination(){return copy.destination;}
    String destinationName(){return copy.destinationName;}
}
