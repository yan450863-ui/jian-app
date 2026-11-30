// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive.core;

import static cn.jianapp.archive.core.ArchiveEngine.*;
import static cn.jianapp.archive.core.ArchivePaths.*;
import java.io.*;
import java.util.Arrays;
import java.util.zip.CRC32;

/** Bounds container metadata before library constructors allocate entry/header collections. */
final class ArchivePreflight {
    static Format scan(File file, Control c) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] signature = new byte[(int)Math.min(8, in.length())]; in.readFully(signature);
            if (starts(signature, new byte[]{'P','K',3,4}) || starts(signature, new byte[]{'P','K',5,6})) { zip(in,c); return Format.ZIP; }
            if (starts(signature, new byte[]{0x37,0x7a,(byte)0xbc,(byte)0xaf,0x27,0x1c})) { seven(in,c); return Format.SEVEN_Z; }
            if (starts(signature, new byte[]{'R','a','r','!',0x1a,7,0})) { rar(in,c,false); return Format.RAR; }
            if (starts(signature, new byte[]{'R','a','r','!',0x1a,7,1,0})) { rar(in,c,true); return Format.RAR; }
            throw fail(ErrorCode.UNSUPPORTED, "仅支持带标准文件头的 ZIP、7z 和 RAR；不支持自解压程序或不完整分卷。");
        }
    }
    private static boolean starts(byte[] a,byte[] b){return a.length>=b.length&&Arrays.equals(Arrays.copyOf(a,b.length),b);}
    private static long u32(RandomAccessFile f)throws IOException{return Integer.toUnsignedLong(Integer.reverseBytes(f.readInt()));}
    private static int u16(RandomAccessFile f)throws IOException{return Short.toUnsignedInt(Short.reverseBytes(f.readShort()));}
    private static long u64(RandomAccessFile f)throws IOException{long n=Long.reverseBytes(f.readLong());if(n<0)throw fail(ErrorCode.LIMIT_EXCEEDED,"归档数值超过可处理范围。");return n;}
    private static void range(long start,long size,long length)throws IOException{if(start<0||size<0||start>length||size>length-start)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"归档数据范围无效或已截断。");}
    private static void metadata(long bytes,Control c)throws IOException{if(bytes>c.limits.maxMetadataBytes)throw fail(ErrorCode.LIMIT_EXCEEDED,"归档目录元数据超过预算。");}
    private static void zip(RandomAccessFile in,Control c)throws IOException{
        long length=in.length(),eocd=-1;
        for(long p=length-22;p>=Math.max(0,length-65557);p--){check(c);in.seek(p);if(u32(in)==0x06054b50L){in.seek(p+20);if(p+22+u16(in)==length){eocd=p;break;}}}
        if(eocd<0)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"ZIP 缺少完整中央目录。");
        in.seek(eocd+4);int disk=u16(in),startDisk=u16(in),local=u16(in),count16=u16(in);long bytes=u32(in),offset=u32(in),count=count16;
        if(disk!=0||startDisk!=0||local!=count16)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 ZIP，请先合并完整归档。");
        if(count16==65535||bytes==0xffffffffL||offset==0xffffffffL){
            if(eocd<20)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"ZIP64 定位记录缺失。");
            in.seek(eocd-20);if(u32(in)!=0x07064b50L||u32(in)!=0)throw fail(ErrorCode.UNSUPPORTED,"ZIP64 分卷或定位记录不受支持。");
            long z=u64(in);if(u32(in)!=1)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 ZIP64。");range(z,56,eocd-20);
            in.seek(z);if(u32(in)!=0x06064b50L)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"ZIP64 文件头错误。");
            long record=u64(in);range(z+12,record,eocd-20);in.seek(z+16);
            if(u32(in)!=0||u32(in)!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 ZIP64。");
            long diskEntries=u64(in);count=u64(in);if(diskEntries!=count)throw fail(ErrorCode.UNSUPPORTED,"ZIP64 分卷目录不受支持。");bytes=u64(in);offset=u64(in);
        }
        if(count>c.limits.maxEntries)throw fail(ErrorCode.LIMIT_EXCEEDED,"ZIP 条目数超过预算。");metadata(bytes,c);range(offset,bytes,eocd);
        long end=offset+bytes;in.seek(offset);
        for(long i=0;i<count;i++){
            check(c);long p=in.getFilePointer();range(p,46,end);if(u32(in)!=0x02014b50L)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"ZIP 中央目录条目损坏。");
            in.seek(p+28);int name=u16(in),extra=u16(in),comment=u16(in),entryDisk=u16(in);
            if(entryDisk!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷条目。");
            if(name==0||name>16384)throw fail(ErrorCode.UNSAFE_PATH,"ZIP 条目名为空或过长。");
            long size=46L+name+extra+comment;range(p,size,end);in.seek(p+size);
        }
        if(in.getFilePointer()!=end)throw fail(ErrorCode.UNSUPPORTED,"ZIP 中央目录包含未支持的附加记录。");
    }
    private static void seven(RandomAccessFile in,Control c)throws IOException{
        range(0,32,in.length());in.seek(8);long crc=u32(in);byte[] start=new byte[20];in.readFully(start);CRC32 digest=new CRC32();digest.update(start);
        if(digest.getValue()!=crc)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 文件头校验失败。");
        in.seek(12);long offset=u64(in),size=u64(in);if(offset>Long.MAX_VALUE-32)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 偏移超限。");range(32+offset,size,in.length());metadata(size,c);
        SevenZGuard.inspect(in,32+offset,size,c);
    }
    private static void rar(RandomAccessFile in,Control c,boolean v5)throws IOException{
        long position=v5?8:7,meta=0;int headers=0,entries=0;boolean ended=false;
        while(position<in.length()){
            check(c);if(++headers>(long)c.limits.maxEntries*3+32)throw fail(ErrorCode.LIMIT_EXCEEDED,"RAR 元数据条目超过预算。");
            in.seek(position);long header,data=0;
            if(v5){
                range(position,7,in.length());in.skipBytes(4);long n=vint(in);long body=in.getFilePointer();header=body-position+n;metadata(n,c);range(position,header,in.length());
                long type=vint(in),flags=vint(in);if((flags&1)!=0)vint(in);if((flags&2)!=0)data=vint(in);
                if((type==2||type==3)&&++entries>c.limits.maxEntries)throw fail(ErrorCode.LIMIT_EXCEEDED,"RAR 条目数超过预算。");
                if(type==4)throw fail(ErrorCode.UNSUPPORTED,"首版不支持加密 RAR，请使用其他应用或转换为 ZIP/7z。");
                if(type==1&&(vint(in)&1)!=0||(flags&24)!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR。");
                if(type==5){if((vint(in)&1)!=0)throw fail(ErrorCode.UNSUPPORTED,"RAR 还需要后续分卷。");ended=true;}
                if(in.getFilePointer()>position+header)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"RAR5 文件头截断。");
            }else{
                range(position,7,in.length());in.skipBytes(2);int type=in.readUnsignedByte(),flags=u16(in);header=u16(in);if(header<7)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"RAR 文件头长度错误。");range(position,header,in.length());
                if(type==0x73){if((flags&0x80)!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持加密 RAR。");if((flags&1)!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR。");}
                if((flags&0x8000)!=0){if(header<11)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"RAR 数据长度缺失。");data=u32(in);}
                if(type==0x74){if(++entries>c.limits.maxEntries)throw fail(ErrorCode.LIMIT_EXCEEDED,"RAR 条目数超过预算。");if((flags&4)!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持加密 RAR 条目。");if((flags&3)!=0)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR 条目。");if((flags&0x100)!=0){if(header<40)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"RAR 大文件头截断。");in.seek(position+32);long high=u32(in);if(high>0x7fffffffL)throw fail(ErrorCode.LIMIT_EXCEEDED,"RAR 数据长度超限。");data|=high<<32;}}
                if(type==0x7b)ended=true;
            }
            meta+=header;metadata(meta,c);range(position+header,data,in.length());position+=header+data;
            if(ended){if(position!=in.length())throw fail(ErrorCode.UNSUPPORTED,"RAR 结束标记后仍有附加数据。");break;}
        }
        if(!ended)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"RAR 缺少完整结束标记。");
    }
    private static long vint(RandomAccessFile in)throws IOException{
        long value=0;for(int n=0;n<9;n++){int b=in.readUnsignedByte();value|=(long)(b&127)<<(n*7);if((b&128)==0)return value;}
        throw fail(ErrorCode.LIMIT_EXCEEDED,"RAR 数值超过可处理范围。");
    }
}
