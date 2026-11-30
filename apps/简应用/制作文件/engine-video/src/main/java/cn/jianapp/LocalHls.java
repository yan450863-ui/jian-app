package cn.jianapp;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

/** Builds a finite, local-only HLS input. No original playlist is passed to FFmpeg. */
final class LocalHls {
    interface Source { InputStream open(String path) throws IOException; long size(String path) throws IOException; }
    interface Progress { void update(String message, int percent); }
    static final class Plan {
        final String text;
        final LinkedHashMap<String,String> resources;
        final Set<String> keys;
        final double seconds;
        final int segments;
        final long bytes;
        Plan(String text, LinkedHashMap<String,String> resources, Set<String> keys, double seconds, int segments, long bytes) {
            this.text=text; this.resources=resources; this.keys=keys; this.seconds=seconds; this.segments=segments; this.bytes=bytes;
        }
    }
    private static final Pattern URI_ATTRIBUTE = Pattern.compile("(?:^|,)URI=\"([^\"]+)\"");
    private static final Set<String> SIMPLE = new HashSet<>(Arrays.asList("#EXTM3U", "#EXT-X-VERSION", "#EXT-X-TARGETDURATION", "#EXT-X-MEDIA-SEQUENCE", "#EXT-X-DISCONTINUITY-SEQUENCE", "#EXT-X-PLAYLIST-TYPE", "#EXT-X-ENDLIST", "#EXT-X-INDEPENDENT-SEGMENTS", "#EXT-X-DISCONTINUITY", "#EXT-X-BYTERANGE"));

    static Plan inspect(Source source, String playlist, AtomicBoolean cancel) throws IOException {
        String text;
        try (InputStream input=source.open(playlist); ByteArrayOutputStream output=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[8192]; int count;
            while ((count=input.read(buffer))!=-1) {
                check(cancel);
                if (output.size()+count>2*1024*1024) throw new IOException("M3U8 清单超过 2 MB，暂不支持。");
                output.write(buffer,0,count);
            }
            text=new String(output.toByteArray(),StandardCharsets.UTF_8).replace("\uFEFF", "");
        }
        if (!text.trim().startsWith("#EXTM3U")) throw new IOException("这不是有效的 M3U8 清单。");
        LinkedHashMap<String,String> files=new LinkedHashMap<>();
        Set<String> keys=new HashSet<>();
        StringBuilder rewritten=new StringBuilder();
        double duration=0; int segments=0; boolean end=false, pending=false;
        for (String raw:text.split("\\r?\\n")) {
            check(cancel);
            String line=raw.trim(); if(line.isEmpty()) continue;
            String tag=line.contains(":") ? line.substring(0,line.indexOf(':')) : line;
            if (tag.equals("#EXT-X-STREAM-INF") || tag.equals("#EXT-X-MEDIA"))
                throw new IOException("这是多画质或独立音轨目录。请选择其中含视频片段的媒体清单；第一版暂不合并独立音轨。");
            if (tag.equals("#EXT-X-GAP") || tag.equals("#EXT-X-SKIP") || tag.equals("#EXT-X-PART") || tag.equals("#EXT-X-DEFINE"))
                throw new IOException("清单含缺失片段、低延迟直播或变量引用，暂不支持。");
            if (tag.equals("#EXTINF")) {
                if (pending) throw new IOException("清单缺少视频片段路径。");
                try {
                    double value=Double.parseDouble(line.substring(8).split(",",2)[0]);
                    if (!Double.isFinite(value)||value<=0) throw new NumberFormatException();
                    duration+=value;
                } catch (RuntimeException e) { throw new IOException("清单中的视频时长无效。",e); }
                pending=true; rewritten.append(line).append('\n');
            } else if (!line.startsWith("#")) {
                if (!pending || end) throw new IOException("清单片段顺序不完整。");
                if (++segments>20000) throw new IOException("片段超过 20000 个，暂不支持。");
                String path=resolve(playlist,line);
                rewritten.append(register(files,path,false)).append('\n'); pending=false;
            } else if (tag.equals("#EXT-X-KEY") || tag.equals("#EXT-X-MAP")) {
                boolean key=tag.equals("#EXT-X-KEY");
                String attrs=line.substring(line.indexOf(':')+1);
                if (key && attribute(attrs,"METHOD").equals("NONE")) { rewritten.append("#EXT-X-KEY:METHOD=NONE\n"); continue; }
                if (key && (!attribute(attrs,"METHOD").equals("AES-128") ||
                        (!attribute(attrs,"KEYFORMAT").isEmpty() && !attribute(attrs,"KEYFORMAT").equals("identity"))))
                    throw new IOException("此视频使用暂不支持的加密方式。仅支持带本地密钥的 AES-128，不支持 DRM。");
                Matcher match=URI_ATTRIBUTE.matcher(attrs);
                if(!match.find()) throw new IOException("清单缺少初始化文件或密钥路径。");
                String path=resolve(playlist,match.group(1));
                String name=register(files,path,key); if(key) keys.add(path);
                rewritten.append(tag).append(':');
                if(key) rewritten.append("METHOD=AES-128,");
                rewritten.append("URI=\"").append(name).append('"');
                String extra=attribute(attrs,key?"IV":"BYTERANGE");
                if(!extra.isEmpty()) {
                    if(!extra.matches(key?"0[xX][0-9a-fA-F]{1,32}":"[0-9]+(?:@[0-9]+)?")) throw new IOException("清单中的密钥 IV 或文件范围无效。");
                    rewritten.append(key?",IV=":",BYTERANGE=\"").append(extra);
                    if(!key) rewritten.append('"');
                }
                rewritten.append('\n');
            } else if(SIMPLE.contains(tag)) {
                if(tag.equals("#EXT-X-ENDLIST")) end=true;
                rewritten.append(line).append('\n');
            } else if(line.contains("URI=")) {
                throw new IOException("清单包含暂不支持的外部文件引用。");
            }
        }
        if(!end) throw new IOException("清单没有结束标记，可能是尚未下载完整的直播缓存。请使用下载完成的本地清单。");
        if(segments==0||pending) throw new IOException("清单没有完整的视频片段。");
        long total=0;
        for(String path:files.keySet()) {
            check(cancel);
            long size=source.size(path);
            if(size==0) throw new IOException("文件为空："+path);
            if(keys.contains(path)&&size>=0&&size!=16) throw new IOException("AES-128 密钥应为 16 字节："+path);
            if(size<0) total=-1;
            else if(total>=0) total=Math.addExact(total,size);
        }
        return new Plan(rewritten.toString(),files,keys,duration,segments,total);
    }
    private static String attribute(String attrs,String key) {
        Matcher m=Pattern.compile("(?:^|,)"+key+"=(?:\"([^\"]*)\"|([^,]*))").matcher(attrs);
        return m.find()?(m.group(1)!=null?m.group(1):m.group(2)):"";
    }
    private static String register(LinkedHashMap<String,String> files,String path,boolean key) {
        String name=files.get(path);
        if(name==null) {
            String suffix=path.lastIndexOf('.')>=0?path.substring(path.lastIndexOf('.')):".bin";
            if(!suffix.matches("\\.[A-Za-z0-9]{1,8}")) suffix=".bin";
            name=String.format(Locale.ROOT,"resource_%05d%s",files.size(),key?".key":suffix);
            files.put(path,name);
        }
        return name;
    }
    static String resolve(String playlist,String reference) throws IOException {
        if(reference.contains("\\")||reference.contains("\u0000")||reference.startsWith("/")||reference.contains("{$"))
            throw new IOException("片段路径不是所选文件夹内的相对路径："+reference);
        String path;
        try {
            URI uri=new URI(reference.replace(" ","%20"));
            if(uri.isAbsolute()||uri.getRawAuthority()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)
                throw new IOException("清单仍引用网络地址或绝对路径，请使用指向本地片段的清单："+reference);
            path=uri.getPath();
        } catch(java.net.URISyntaxException e) { throw new IOException("片段路径无效："+reference,e); }
        if(path==null||path.isEmpty()||path.startsWith("/")||path.contains("\\")||path.indexOf('\0')>=0)
            throw new IOException("片段路径无效："+reference);
        String parent=playlist.contains("/")?playlist.substring(0,playlist.lastIndexOf('/')+1):"";
        Deque<String> parts=new ArrayDeque<>();
        for(String piece:(parent+path).split("/")) {
            if(piece.isEmpty()||piece.equals(".")) continue;
            if(piece.equals("..")) { if(parts.isEmpty()) throw new IOException("片段位于所选文件夹之外，请选择包含它们的上级文件夹。"); parts.removeLast(); }
            else parts.addLast(piece);
        }
        return String.join("/",parts);
    }
    static void stage(Source source,Plan plan,File directory,AtomicBoolean cancel,Progress progress) throws IOException {
        long done=0;
        byte[] buffer=new byte[128*1024];
        for(Map.Entry<String,String> item:plan.resources.entrySet()) {
            check(cancel);
            File target=new File(directory,item.getValue());
            long size=0;
            try(InputStream in=source.open(item.getKey()); OutputStream out=new FileOutputStream(target)) {
                int n;
                while((n=in.read(buffer))!=-1) {
                    check(cancel);
                    if(directory.getUsableSpace()<32L*1024*1024) throw new IOException("手机可用空间不足，请清理空间后重试。");
                    out.write(buffer,0,n); done+=n; size+=n;
                    progress.update("正在读取本地片段…",plan.bytes>0?(int)Math.min(35,done*35.0/plan.bytes):-1);
                }
            }
            if(size==0 || (plan.keys.contains(item.getKey())&&size!=16)) throw new IOException("文件读取不完整："+item.getKey());
            long expected=source.size(item.getKey());
            if(expected>=0&&size!=expected) throw new IOException("视频文件在读取期间发生变化，请重试。");
        }
        try(Writer writer=new OutputStreamWriter(new FileOutputStream(new File(directory,"input.m3u8")),StandardCharsets.UTF_8)) { writer.write(plan.text); }
    }
    static void check(AtomicBoolean cancel) { if(cancel.get()||Thread.currentThread().isInterrupted()) throw new CancellationException(); }
}
