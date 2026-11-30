package com.simpleplayer.app;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Bounded local metadata parsing; never downloads lyrics or reads audio into memory. */
final class LyricsProbe {
    enum Result { PRESENT, ABSENT, UNSUPPORTED, INCOMPLETE }
    private static final int LIMIT = 4 * 1024 * 1024;
    String lyrics = "";
    Result result;
    static LyricsProbe inspect(InputStream input, String name) {
        LyricsProbe probe = new LyricsProbe();
        probe.result = probe.read(input, name); return probe;
    }
    static Result detect(InputStream input, String name) { return inspect(input,name).result; }
    private Result read(InputStream input, String name) {
        try {
            String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            DataInputStream in = new DataInputStream(input);
            switch (extension) {
                case "mp3": case "aac": return id3(in);
                case "flac": return flac(in);
                case "m4a": case "mp4": return atoms(in, Long.MAX_VALUE, 0) ? Result.PRESENT : Result.ABSENT;
                default: return Result.UNSUPPORTED;
            }
        } catch (IOException | RuntimeException error) { return Result.INCOMPLETE; }
    }
    private static byte[] bytes(DataInputStream in, int count) throws IOException {
        if (count < 0 || count > LIMIT) throw new IOException("tag limit");
        byte[] data = new byte[count]; in.readFully(data); return data;
    }
    private static void skip(DataInputStream in, long count) throws IOException {
        if (count < 0) throw new IOException("bad size");
        while (count > 0) {
            long n = in.skip(count);
            if (n <= 0) { if (in.read() < 0) throw new EOFException(); n = 1; }
            count -= n;
        }
    }
    private static int sync(byte[] b, int p) {
        return ((b[p]&127)<<21)|((b[p+1]&127)<<14)|((b[p+2]&127)<<7)|(b[p+3]&127);
    }
    private static int big(byte[] b, int p) {
        return ((b[p]&255)<<24)|((b[p+1]&255)<<16)|((b[p+2]&255)<<8)|(b[p+3]&255);
    }
    private Result id3(DataInputStream in) throws IOException {
        byte[] h = bytes(in, 10);
        if (h[0]!='I' || h[1]!='D' || h[2]!='3') return Result.ABSENT;
        int version = h[3];
        if (version < 2 || version > 4) return Result.UNSUPPORTED;
        byte[] tag = bytes(in, sync(h, 6));
        if ((h[5] & 0x80) != 0) {
            ByteArrayOutputStream clean = new ByteArrayOutputStream();
            for (int i=0; i<tag.length; i++) {
                clean.write(tag[i]);
                if ((tag[i]&255)==255 && i+1<tag.length && tag[i+1]==0) i++;
            }
            tag = clean.toByteArray();
        }
        int p = 0;
        if ((h[5]&0x40)!=0) {
            if (version == 2) return Result.UNSUPPORTED;
            if (tag.length < 4) return Result.INCOMPLETE;
            p = version == 4 ? sync(tag,0) : big(tag,0)+4;
        }
        int header = version == 2 ? 6 : 10;
        while (p + header <= tag.length && tag[p]!=0) {
            String id = new String(tag,p,version==2?3:4,StandardCharsets.ISO_8859_1);
            int size = version == 2 ? ((tag[p+3]&255)<<16)|((tag[p+4]&255)<<8)|(tag[p+5]&255)
                    : version == 4 ? sync(tag,p+4) : big(tag,p+4);
            if (size < 0 || size > tag.length-p-header) return Result.INCOMPLETE;
            if (id.equals("USLT") || id.equals("ULT") || id.equals("SYLT") || id.equals("SLT")) {
                boolean synced = id.equals("SYLT") || id.equals("SLT");
                int begin = p + header;
                if (size > (synced ? 6 : 4)) {
                    int encoding = tag[begin]&255;
                    int textStart = terminator(tag, begin+(synced?6:4), begin+size, encoding);
                    if (textStart < begin+size) {
                        if (synced) {
                            StringBuilder lines=new StringBuilder();
                            int cursor=textStart;
                            while(cursor<begin+size) {
                                int next=terminator(tag,cursor,begin+size,encoding);
                                int terminatorSize=encoding==1||encoding==2?2:1;
                                if(next+4>begin+size) break;
                                String line=decode(tag,cursor,Math.max(0,next-cursor-terminatorSize),encoding).trim();
                                int timestamp=big(tag,next);
                                if(!line.isEmpty()) {
                                    if(tag[begin+4]==2 && timestamp>=0)
                                        lines.append(String.format(Locale.ROOT,"[%02d:%02d.%03d]",timestamp/60000,timestamp/1000%60,timestamp%1000));
                                    lines.append(line).append('\n');
                                }
                                cursor=next+4;
                            }
                            lyrics=lines.toString().trim();
                        } else lyrics=decode(tag,textStart,begin+size-textStart,encoding).trim();
                        if(!lyrics.isEmpty()) return Result.PRESENT;
                    }
                }
            } else if (id.equals("TXXX") || id.equals("TXX")) {
                int begin=p+header;
                if (size>1) {
                    String text=decode(tag,begin+1,size-1,tag[begin]&255);
                    int separator=text.indexOf(0);
                    if (separator>0 && text.substring(0,separator).toUpperCase(Locale.ROOT).contains("LYRICS")
                            && !text.substring(separator+1).trim().isEmpty()) { lyrics=text.substring(separator+1).trim(); return Result.PRESENT; }
                }
            }
            p += header+size;
        }
        return Result.ABSENT;
    }
    private static int terminator(byte[] b,int p,int end,int encoding) {
        int step=encoding==1||encoding==2?2:1;
        for (;p+step<=end;p+=step)
            if (b[p]==0 && (step==1||b[p+1]==0)) return p+step;
        return end;
    }
    private static String decode(byte[] b,int p,int size,int encoding) {
        Charset charset=encoding==1?StandardCharsets.UTF_16:encoding==2?StandardCharsets.UTF_16BE:
                encoding==3?StandardCharsets.UTF_8:StandardCharsets.ISO_8859_1;
        return new String(b,p,size,charset);
    }
    private Result flac(DataInputStream in) throws IOException {
        if (in.readInt()!=0x664C6143) return Result.UNSUPPORTED;
        boolean last;
        do {
            int type=in.readUnsignedByte(); last=(type&128)!=0;
            int size=(in.readUnsignedByte()<<16)|(in.readUnsignedByte()<<8)|in.readUnsignedByte();
            if ((type&127)==4) {
                DataInputStream comments=new DataInputStream(new ByteArrayInputStream(bytes(in,size)));
                int vendor=Integer.reverseBytes(comments.readInt()); skip(comments,vendor);
                int count=Integer.reverseBytes(comments.readInt());
                if (count<0||count>100000) throw new IOException("comment count");
                for(int i=0;i<count;i++) {
                    int length=Integer.reverseBytes(comments.readInt());
                    String text=new String(bytes(comments,length),StandardCharsets.UTF_8);
                    int split=text.indexOf('=');
                    if(split>0 && text.substring(0,split).toUpperCase(Locale.ROOT).contains("LYRICS")
                            && !text.substring(split+1).trim().isEmpty()) { lyrics=text.substring(split+1).trim(); return Result.PRESENT; }
                }
            } else skip(in,size);
        } while(!last);
        return Result.ABSENT;
    }
    private boolean atoms(DataInputStream in,long remaining,int depth) throws IOException {
        if(depth>8) throw new IOException("atom depth");
        while(remaining>=8) {
            int first=in.read();
            if(first<0) { if(remaining!=Long.MAX_VALUE) throw new EOFException(); return false; }
            long size=((long)first<<24)|((long)in.readUnsignedByte()<<16)|((long)in.readUnsignedByte()<<8)|in.readUnsignedByte();
            String type=new String(bytes(in,4),StandardCharsets.ISO_8859_1);
            int header=8;
            if(size==1) { size=in.readLong(); header=16; }
            if(size==0) return false;
            if(size<header || size>remaining) throw new IOException("atom size");
            long payload=size-header;
            if(type.equals("©lyr")) {
                byte[] text=bytes(in,(int)Math.min(payload,LIMIT+1L));
                if(payload>12) {
                    String value=new String(text,Math.min(16,text.length),Math.max(0,text.length-16),StandardCharsets.UTF_8);
                    if(!value.trim().isEmpty()) { lyrics=value.trim(); return true; }
                }
            } else if(type.equals("moov")||type.equals("udta")||type.equals("ilst")||type.equals("meta")) {
                if(type.equals("meta")) { skip(in,4); payload-=4; }
                if(atoms(in,payload,depth+1)) return true;
            } else skip(in,payload);
            if(remaining!=Long.MAX_VALUE) remaining-=size;
        }
        if(remaining>0 && remaining!=Long.MAX_VALUE) skip(in,remaining);
        return false;
    }
}
