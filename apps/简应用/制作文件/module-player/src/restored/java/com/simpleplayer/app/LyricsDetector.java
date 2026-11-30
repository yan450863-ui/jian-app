package com.simpleplayer.app;

import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.Locale;

final class LyricsDetector {
    static final class Result {
        final String report, text;
        Result(String report, String text) { this.report=report; this.text=text; }
    }
    static Result inspect(Context context, Uri uri, String name) {
        String lyrics = "";
        LyricsProbe.Result embedded;
        try (InputStream input=context.getContentResolver().openInputStream(uri)) {
            if(input==null) embedded=LyricsProbe.Result.INCOMPLETE;
            else { LyricsProbe probe=LyricsProbe.inspect(input,name); embedded=probe.result; lyrics=probe.lyrics; }
        } catch(Exception error) { embedded=LyricsProbe.Result.INCOMPLETE; }
        String inside=embedded==LyricsProbe.Result.PRESENT?"检测到内嵌歌词":
                embedded==LyricsProbe.Result.ABSENT?"未检测到内嵌歌词":
                embedded==LyricsProbe.Result.UNSUPPORTED?"此格式暂不支持内嵌歌词检测":"内嵌歌词未能完整检查";
        String sidecar="同名 LRC：未能检查，请先在“打开所在文件夹”中授权目录";
        String stem=name.lastIndexOf('.')>0?name.substring(0,name.lastIndexOf('.')):name;
        try {
            if("file".equals(uri.getScheme())) {
                File parent=new File(uri.getPath()).getParentFile();
                File[] files=parent==null?null:parent.listFiles();
                if(files!=null) {
                    sidecar="同名 LRC：未找到";
                    for(File file:files) if(file.getName().equalsIgnoreCase(stem+".lrc") && file.isFile()) {
                        sidecar=file.length()>0?"同名 LRC：已找到":"同名 LRC：文件为空";
                        if(file.length()>0) try(InputStream input=new FileInputStream(file)) { lyrics=readText(input); }
                        break;
                    }
                }
            } else {
                Uri document=FolderNavigator.initialDocument(context,uri);
                for(UriPermission permission:context.getContentResolver().getPersistedUriPermissions()) {
                    if(!permission.isReadPermission()) continue;
                    Uri parent=FolderNavigator.parentInTree(context,permission.getUri(),document);
                    if(parent==null) continue;
                    Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(permission.getUri(),
                            DocumentsContract.getDocumentId(parent));
                    try(Cursor cursor=context.getContentResolver().query(children,new String[]{
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_DOCUMENT_ID},null,null,null)) {
                        if(cursor==null) continue;
                        sidecar="同名 LRC：未找到";
                        while(cursor.moveToNext()) if((stem+".lrc").equalsIgnoreCase(cursor.getString(0))) {
                            sidecar=!cursor.isNull(1)&&cursor.getLong(1)==0?"同名 LRC：文件为空":"同名 LRC：已找到";
                            Uri lrc=DocumentsContract.buildDocumentUriUsingTree(permission.getUri(),cursor.getString(2));
                            try(InputStream input=context.getContentResolver().openInputStream(lrc)) {
                                if(input!=null) { String local=readText(input); if(!local.trim().isEmpty()) lyrics=local; }
                            }
                            break;
                        }
                    }
                    break;
                }
            }
        } catch(Exception ignored) { /* Report the unverified directory instead of claiming absence. */ }
        return new Result(inside+"\n"+sidecar, lyrics);
    }
    private static String readText(InputStream input) throws IOException {
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        byte[] buffer=new byte[4096]; int count;
        while((count=input.read(buffer))!=-1) {
            if(output.size()+count>1024*1024) throw new IOException("歌词文件过大");
            output.write(buffer,0,count);
        }
        byte[] data=output.toByteArray();
        if(data.length>=2 && ((data[0]&255)==255 && (data[1]&255)==254 || (data[0]&255)==254 && (data[1]&255)==255))
            return new String(data,java.nio.charset.StandardCharsets.UTF_16);
        String text=new String(data,java.nio.charset.StandardCharsets.UTF_8);
        if(text.indexOf((char)0xFFFD)>=0) text=new String(data,java.nio.charset.Charset.forName("GB18030"));
        return text.replace(String.valueOf((char)0xFEFF),"");
    }}
