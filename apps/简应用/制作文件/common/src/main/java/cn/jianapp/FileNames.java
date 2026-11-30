package cn.jianapp;
import java.util.*;
final class FileNames {
    static String displayName(android.content.Context context, android.net.Uri uri, String fallback){
        try(android.database.Cursor cursor=context.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst())return safeName(cursor.getString(0));
        }catch(Exception ignored){}
        return fallback;
    }
    static String safeName(String value){
        if(value==null||value.trim().isEmpty())return "文件";
        String n=value.replaceAll("[\\\\/\\p{Cntrl}]","_");
        return n.length()>200?n.substring(n.length()-200):n;
    }
}
