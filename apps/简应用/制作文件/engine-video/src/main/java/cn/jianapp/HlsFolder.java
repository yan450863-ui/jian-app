package cn.jianapp;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A snapshot of the tree selected by the user; all paths stay within this grant. */
final class HlsFolder implements LocalHls.Source {
    private final ContentResolver resolver;
    private final Uri tree;
    private final Map<String,Entry> entries=new LinkedHashMap<>();
    final List<String> playlists=new ArrayList<>();
    private int count;
    private static final class Entry {
        final Uri uri; final long size;
        Entry(Uri uri,long size){this.uri=uri;this.size=size;}
    }
    HlsFolder(ContentResolver resolver,Uri tree,AtomicBoolean cancelled) throws IOException {
        this.resolver=resolver;this.tree=tree;
        scan(DocumentsContract.getTreeDocumentId(tree),"",0,new HashSet<>(),cancelled);
        Collections.sort(playlists);
        if(playlists.isEmpty()) throw new IOException("所选文件夹内没有 M3U8 清单。请选择包含清单和视频片段的文件夹。");
    }
    private void scan(String id,String prefix,int depth,Set<String> visited,AtomicBoolean cancel) throws IOException {
        LocalHls.check(cancel);
        if(depth>12) throw new IOException("文件夹层级过深，请选择更接近视频的文件夹。");
        if(!visited.add(id)) throw new IOException("文件夹存在循环引用。");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        String[] columns={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE};
        try(Cursor cursor=resolver.query(children,columns,null,null,null)) {
            if(cursor==null) throw new IOException("无法读取文件夹，请重新选择。");
            while(cursor.moveToNext()) {
                LocalHls.check(cancel);
                if(++count>25000) throw new IOException("文件夹超过 25000 项，请只选择这部视频所在的文件夹。");
                String child=cursor.getString(0),name=cursor.getString(1),mime=cursor.getString(2);
                if(name==null||name.equals(".")||name.equals("..")||name.contains("/")||name.contains("\\")) throw new IOException("文件夹中包含无法识别的文件名。");
                String path=prefix+name;
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) scan(child,path+"/",depth+1,visited,cancel);
                else {
                    if(entries.containsKey(path)) throw new IOException("存在同名文件，无法确定视频片段："+path);
                    entries.put(path,new Entry(DocumentsContract.buildDocumentUriUsingTree(tree,child),cursor.isNull(3)?-1:cursor.getLong(3)));
                    if(name.toLowerCase(Locale.ROOT).endsWith(".m3u8")) playlists.add(path);
                }
            }
        } catch(SecurityException e){throw new IOException("文件夹访问权限失效，请重新选择。",e);}
    }
    private Entry entry(String path)throws IOException{
        Entry entry=entries.get(path);
        if(entry==null) throw new IOException("缺少本地文件："+path+"\n请把清单引用的所有片段、初始化文件和密钥放到对应位置。");
        return entry;
    }
    public InputStream open(String path)throws IOException{
        InputStream input=resolver.openInputStream(entry(path).uri);
        if(input==null)throw new IOException("无法读取："+path);
        return input;
    }
    public long size(String path)throws IOException{return entry(path).size;}
}
