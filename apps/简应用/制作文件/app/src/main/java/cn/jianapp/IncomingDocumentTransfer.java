package cn.jianapp;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.*;
import java.util.UUID;

/** Android SAF adapter. Never guesses a path, deletes a target, or deletes an opaque source URI. */
final class IncomingDocumentTransfer implements IncomingTransfer.Files {
    private final Context context;
    private final ContentResolver resolver;
    private final Uri source;
    final Uri destination;
    final String destinationName;
    private final StructStat originalSource;
    private boolean stableTargetIdentity;
    private StructStat writtenTarget;

    IncomingDocumentTransfer(Context context,Uri source,Uri tree,String mime,String uniqueName)throws Exception{
        this.context=context;this.resolver=context.getContentResolver();this.source=source;
        if(!"content".equals(tree.getScheme())||!DocumentsContract.isTreeUri(tree))throw new IOException("Folder required");
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        String unique=uniqueName;
        try(ParcelFileDescriptor fd=resolver.openFileDescriptor(source,"r")){
            if(fd==null)throw new IOException("Source unavailable");originalSource=Os.fstat(fd.getFileDescriptor());
        }
        Uri created=DocumentsContract.createDocument(resolver,parent,mime,unique);
        if(created==null||!"content".equals(created.getScheme())||!tree.getAuthority().equals(created.getAuthority())
                ||!DocumentsContract.isDocumentUri(context,created))throw new IOException("Invalid created document");
        destination=created;
        String actualName=unique;
        try(Cursor cursor=resolver.query(created,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))actualName=IncomingFileActivity.safeName(cursor.getString(0));
        }catch(RuntimeException ignored){}
        destinationName=actualName;
    }
    static String uniqueName(String name){
        String clean=IncomingFileActivity.safeName(name);int dot=clean.lastIndexOf('.');
        String suffix="-"+UUID.randomUUID().toString().substring(0,8);
        return dot>0?clean.substring(0,dot)+suffix+clean.substring(dot):clean+suffix;
    }
    private boolean uriSame(Uri first,Uri second){
        if(first.equals(second)||first.normalizeScheme().equals(second.normalizeScheme()))return true;
        if(first.getAuthority()!=null&&first.getAuthority().equals(second.getAuthority())
                &&DocumentsContract.isDocumentUri(context,first)&&DocumentsContract.isDocumentUri(context,second)){
            if(DocumentsContract.getDocumentId(first).equals(DocumentsContract.getDocumentId(second)))return true;
        }
        Uri a=null,b=null;
        try{a=resolver.canonicalize(first);}catch(RuntimeException ignored){}
        try{b=resolver.canonicalize(second);}catch(RuntimeException ignored){}
        return a!=null&&(a.equals(second)||(b!=null&&a.equals(b)))||b!=null&&b.equals(first);
    }
    @Override public boolean sameFile()throws Exception{
        if(uriSame(source,destination))return true;
        try(ParcelFileDescriptor a=resolver.openFileDescriptor(source,"r");ParcelFileDescriptor b=resolver.openFileDescriptor(destination,"r")){
            if(a==null||b==null)throw new IOException("Identity unavailable");
            return sameRegular(Os.fstat(a.getFileDescriptor()),Os.fstat(b.getFileDescriptor()));
        }
    }
    private static boolean sameRegular(StructStat a,StructStat b){
        return OsConstants.S_ISREG(a.st_mode)&&OsConstants.S_ISREG(b.st_mode)&&a.st_dev==b.st_dev&&a.st_ino==b.st_ino;
    }
    @Override public InputStream source()throws Exception{return resolver.openInputStream(source);}
    @Override public long expectedSourceLength(){return OsConstants.S_ISREG(originalSource.st_mode)?originalSource.st_size:-1;}
    @Override public OutputStream freshTarget()throws Exception{
        if(uriSame(source,destination))throw new IOException("Same document");
        // A new document must also read as empty. Never truncate a provider-returned existing file.
        try(InputStream before=resolver.openInputStream(destination)){
            if(before==null||before.read()!=-1)throw new IOException("Target not empty");
        }
        ParcelFileDescriptor target=resolver.openFileDescriptor(destination,"wa");
        try{
            if(target==null)throw new IOException("Target unavailable");
            StructStat actual=Os.fstat(target.getFileDescriptor());
            // Append mode never requests truncation. Pipes are valid copy destinations too.
            if((OsConstants.S_ISREG(actual.st_mode)&&actual.st_size!=0)||sameRegular(actual,originalSource))throw new IOException("Target not new empty file");
            stableTargetIdentity=OsConstants.S_ISREG(actual.st_mode);
            writtenTarget=actual;
            try(ParcelFileDescriptor input=resolver.openFileDescriptor(source,"r")){
                if(input==null||sameRegular(actual,Os.fstat(input.getFileDescriptor())))throw new IOException("Same source inode");
            }
            final ParcelFileDescriptor opened=target;
            return new ParcelFileDescriptor.AutoCloseOutputStream(target){
                @Override public void close()throws IOException{
                    IOException failure=null;
                    try{if(stableTargetIdentity)opened.getFileDescriptor().sync();}catch(IOException error){failure=error;}
                    try{super.close();}catch(IOException error){if(failure==null)failure=error;}
                    if(failure!=null)throw failure;
                }
            };
        }catch(Exception failure){if(target!=null)target.close();throw failure;}
    }
    @Override public InputStream target()throws Exception{
        ParcelFileDescriptor target=resolver.openFileDescriptor(destination,"r");
        try{
            if(target==null)throw new IOException("Target unavailable for verification");
            StructStat verifiedTarget=Os.fstat(target.getFileDescriptor());
            if(stableTargetIdentity&&!sameRegular(writtenTarget,verifiedTarget))throw new IOException("Target identity changed");
            return new ParcelFileDescriptor.AutoCloseInputStream(target);
        }catch(Exception failure){if(target!=null)target.close();throw failure;}
    }
}
