package cn.jianapp;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;

final class TextFiles {
    static final int MAX_BYTES=1024*1024, MAX_CHARS=200000;
    static String read(InputStream in)throws IOException{
        if(in==null)throw new IOException("无法读取文件");
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[8192];int n;
        while((n=in.read(b))!=-1){if(out.size()+n>MAX_BYTES)throw new IOException("第一版支持 1 MB 以内的文本文件。");out.write(b,0,n);}
        byte[] bytes=out.toByteArray();Charset cs=StandardCharsets.UTF_8;int start=0;
        if(bytes.length>=3&&(bytes[0]&255)==239&&(bytes[1]&255)==187&&(bytes[2]&255)==191)start=3;
        else if(bytes.length>=2&&(bytes[0]&255)==255&&(bytes[1]&255)==254){cs=StandardCharsets.UTF_16LE;start=2;}
        else if(bytes.length>=2&&(bytes[0]&255)==254&&(bytes[1]&255)==255){cs=StandardCharsets.UTF_16BE;start=2;}
        String text;
        try{text=cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes,start,bytes.length-start)).toString();}
        catch(CharacterCodingException e){throw new IOException("文件不是有效的 UTF-8 或带 BOM 的 UTF-16 文本，请先转换编码。");}
        if(text.indexOf('\0')>=0)throw new IOException("文件可能不是纯文本。");
        if(text.length()>MAX_CHARS)throw new IOException("第一版支持不超过 20 万字符的文本。");return text;
    }
    static String name(Context c,Uri u){return FileNames.displayName(c,u,"文档.md");}
    static String html(String md){
        java.util.List<org.commonmark.Extension> extensions=Arrays.asList(TablesExtension.create(),StrikethroughExtension.create());
        String body=HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true).build().render(Parser.builder().extensions(extensions).build().parse(md));
        return "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'><meta charset='utf-8'><style>body{background:#080c14;color:#edf3ff;font:17px sans-serif;line-height:1.65;overflow-wrap:anywhere;padding:12px 8px;max-width:850px;margin:auto}h1,h2,h3{line-height:1.35;margin-top:1.3em}h1{font-size:1.8em;border-bottom:1px solid #273750;padding-bottom:.35em}h2{font-size:1.45em}p{margin:1em 0}li{margin:.4em 0}hr{border:0;border-top:1px solid #273750}a{color:#73a5ff}pre,code{background:#17253a}pre{padding:14px;overflow:auto;border-radius:10px}code{font-family:monospace}blockquote{border-left:3px solid #4f8dff;margin-left:0;padding-left:16px;color:#b7c9e5}table{border-collapse:collapse;display:block;overflow:auto}td,th{border:1px solid #526481;padding:8px}img{display:none}</style></head><body>"+body+"</body></html>";
    }
}

