package cn.jianapp;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;

/** Native SAF move with explicitly granted direct source parent and target directory. */
final class IncomingDocumentMove implements IncomingNativeMove.Operation {
    private final Context context;
    private final ContentResolver resolver;
    private final Uri original,sourceTree,targetTree;
    private Uri source,parent,target;
    Uri destination;
    String destinationName="";
    IncomingDocumentMove(Context context,Uri original,Uri sourceTree,Uri targetTree){
        this.context=context;resolver=context.getContentResolver();this.original=original;this.sourceTree=sourceTree;this.targetTree=targetTree;
    }
    static boolean supportsMove(Context context,Uri document){
        try{return document!=null&&"content".equals(document.getScheme())&&DocumentsContract.isDocumentUri(context,document)
                &&(flags(context.getContentResolver(),document)&DocumentsContract.Document.FLAG_SUPPORTS_MOVE)!=0;
        }catch(Exception unsupported){return false;}
    }
    static Uri sourceUnderParent(Context context,Uri original,Uri tree)throws Exception{
        Uri source=sourceInParent(context,original,tree);
        if(!supportsMove(context,source))throw new IOException("Provider cannot move this source");
        return source;
    }
    static Uri sourceInParent(Context context,Uri original,Uri tree)throws Exception{
        requireTreeGrant(context,tree);
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        requireDirectory(context.getContentResolver(),parent,false);
        if(!DocumentsContract.isDocumentUri(context,original)||!tree.getAuthority().equals(original.getAuthority()))
            return IncomingSourceAccess.matchInFolder(context,original,tree);
        String sourceId=DocumentsContract.getDocumentId(original);
        if(sourceId.equals(DocumentsContract.getDocumentId(parent))||!directChild(context.getContentResolver(),tree,parent,sourceId))throw new IOException("Select exact direct source folder");
        Uri source=DocumentsContract.buildDocumentUriUsingTree(tree,sourceId);
        try(Cursor c=context.getContentResolver().query(source,new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null)){
            if(c==null||!c.moveToFirst()||DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(0)))throw new IOException("Only individual files can be moved");
        }
        return source;
    }
    @Override public void validate()throws Exception{
        source=sourceUnderParent(context,original,sourceTree);
        requireTreeGrant(context,targetTree);
        if(!sourceTree.getAuthority().equals(targetTree.getAuthority()))throw new IOException("Cross provider move unavailable");
        parent=DocumentsContract.buildDocumentUriUsingTree(sourceTree,DocumentsContract.getTreeDocumentId(sourceTree));
        target=DocumentsContract.buildDocumentUriUsingTree(targetTree,DocumentsContract.getTreeDocumentId(targetTree));
        if(DocumentsContract.getDocumentId(parent).equals(DocumentsContract.getDocumentId(target))
                ||DocumentsContract.getDocumentId(source).equals(DocumentsContract.getDocumentId(target)))throw new IOException("Same source or folder");
        requireDirectory(resolver,target,true);
    }
    @Override public void moveOnce()throws Exception{
        destination=DocumentsContract.moveDocument(resolver,source,parent,target);
    }
    @Override public boolean verifyResult()throws Exception{
        if(destination==null||!"content".equals(destination.getScheme())||!targetTree.getAuthority().equals(destination.getAuthority())
                ||!DocumentsContract.isDocumentUri(context,destination))return false;
        String id=DocumentsContract.getDocumentId(destination);
        if(id.equals(DocumentsContract.getDocumentId(target))||!directChild(resolver,targetTree,target,id)
                ||directChild(resolver,sourceTree,parent,DocumentsContract.getDocumentId(source)))return false;
        // Query through the already granted target tree; never trust an ungranted returned URI.
        destination=DocumentsContract.buildDocumentUriUsingTree(targetTree,id);
        try(Cursor cursor=resolver.query(destination,new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null)){
            if(cursor==null||!cursor.moveToFirst()||DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(1)))return false;
            destinationName=IncomingFileActivity.safeName(cursor.getString(0));return true;
        }
    }
    private static void requireTreeGrant(Context context,Uri tree)throws Exception{
        if(tree==null||!"content".equals(tree.getScheme())||!DocumentsContract.isTreeUri(tree))throw new IOException("Authorized tree required");
        int mode=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if(context.checkUriPermission(tree,android.os.Process.myPid(),android.os.Process.myUid(),mode)!=PackageManager.PERMISSION_GRANTED)throw new IOException("Read/write tree grant required");
    }
    private static void requireDirectory(ContentResolver resolver,Uri document,boolean create)throws Exception{
        try(Cursor c=resolver.query(document,new String[]{DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_FLAGS},null,null,null)){
            if(c==null||!c.moveToFirst()||!DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(0))
                    ||create&&(c.getLong(1)&DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE)==0)throw new IOException("Folder cannot accept move");
        }
    }
    private static long flags(ContentResolver resolver,Uri document)throws Exception{
        try(Cursor c=resolver.query(document,new String[]{DocumentsContract.Document.COLUMN_FLAGS},null,null,null)){
            if(c==null||!c.moveToFirst())throw new IOException("Document unavailable");return c.getLong(0);
        }
    }
    private static boolean directChild(ContentResolver resolver,Uri tree,Uri parent,String child)throws Exception{
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent));
        try(Cursor c=resolver.query(children,new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID},null,null,null)){
            if(c==null)throw new IOException("Folder cannot be enumerated");int count=0;
            while(c.moveToNext()){if(++count>10000)throw new IOException("Folder too large to verify safely");if(child.equals(c.getString(0)))return true;}return false;
        }
    }
}
