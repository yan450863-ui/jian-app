// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive.core;

import static cn.jianapp.archive.core.ArchiveEngine.*;
import static cn.jianapp.archive.core.ArchivePaths.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.zip.*;
import org.tukaani.xz.LZMAInputStream;
import org.tukaani.xz.LZMA2InputStream;

/** Preflights decoder properties before Commons Compress can execute an unbounded AES KDF. */
final class SevenZGuard {
    private final Control c; private final RandomAccessFile file;
    private SevenZGuard(RandomAccessFile f,Control c){file=f;this.c=c;}
    static void inspect(RandomAccessFile file,long offset,long size,Control c)throws IOException{
        if(size>Integer.MAX_VALUE)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 文件头过大。");
        byte[] raw=new byte[(int)size];file.seek(offset);file.readFully(raw);
        new SevenZGuard(file,c).header(ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN),false);
    }
    private int b(ByteBuffer in)throws IOException{check(c);if(!in.hasRemaining())throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 文件头截断。");return in.get()&255;}
    private long number(ByteBuffer in)throws IOException{
        int first=b(in),mask=128;long value=0;
        for(int i=0;i<8;i++){if((first&mask)==0)return value|((long)(first&(mask-1))<<(8*i));value|=(long)b(in)<<(8*i);mask>>=1;}
        if(value<0)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 数值超限。");return value;
    }
    private int count(ByteBuffer in)throws IOException{long n=number(in);if(n>c.limits.maxEntries)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 条目或编码块数量超过预算。");return (int)n;}
    private void skip(ByteBuffer in,long n)throws IOException{if(n<0||n>in.remaining())throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 属性长度错误。");in.position(in.position()+(int)n);}
    private void expect(ByteBuffer in,int expected)throws IOException{if(b(in)!=expected)throw fail(ErrorCode.UNSUPPORTED,"7z 目录结构暂不支持。");}
    private boolean crc(ByteBuffer in,int count)throws IOException{
        int all=b(in),present=count;
        if(all==0){present=0;int bits=0;for(int i=0;i<count;i++){if((i&7)==0)bits=b(in);if((bits&(128>>(i&7)))!=0)present++;}}
        skip(in,4L*present);return present==count;
    }
    private static final class Coder {long id;byte[] properties;}
    private static final class Folder {List<Coder> coders=new ArrayList<>();long unpack;int sub=1;boolean crc;}
    private static final class Streams {long offset;long[] sizes=new long[0];List<Folder> folders=new ArrayList<>();}
    private void properties(Coder coder)throws IOException{
        byte[] p=coder.properties;
        if(coder.id==0x06f10701L){
            if(p.length<2||(p[0]&63)>20&&(p[0]&63)!=63)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 密码计算成本过高，已停止处理。");
        }else if(coder.id==0x21){
            if(p.length!=1||(p[0]&255)>40)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"LZMA2 字典属性错误。");
            int property=p[0]&255;long dict=property==40?0xffffffffL:(long)(2|(property&1))<<((property/2)+11);
            if(dict>Integer.MAX_VALUE||LZMA2InputStream.getMemoryUsage((int)dict)>c.limits.dictionaryKiB)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z LZMA2 字典超过预算。");
        }else if(coder.id==0x030101){
            if(p.length!=5)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"LZMA 属性错误。");long dict=ByteBuffer.wrap(p,1,4).order(ByteOrder.LITTLE_ENDIAN).getInt()&0xffffffffL;
            if(dict>Integer.MAX_VALUE||LZMAInputStream.getMemoryUsage((int)dict,p[0])>c.limits.dictionaryKiB)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z LZMA 字典超过预算。");
        }else if(coder.id!=0&&coder.id!=0x040108&&coder.id!=0x040202&&coder.id!=3
                &&coder.id!=0x03030103&&coder.id!=0x03030205&&coder.id!=0x03030401&&coder.id!=0x03030501&&coder.id!=0x03030701&&coder.id!=0x03030805)
            throw fail(ErrorCode.UNSUPPORTED,"7z 使用首版未支持的压缩或过滤方法。");
    }
    private Folder folder(ByteBuffer in)throws IOException{
        Folder f=new Folder();long coderCount=number(in);if(coderCount<1||coderCount>4)throw fail(ErrorCode.UNSUPPORTED,"7z 编码链过于复杂。");int coders=(int)coderCount;
        int compressionCoders=0;
        for(int i=0;i<coders;i++){
            int flags=b(in),idSize=flags&15;if(idSize<1||idSize>8||(flags&0x80)!=0)throw fail(ErrorCode.UNSUPPORTED,"7z 编码器描述不受支持。");
            Coder coder=new Coder();for(int j=0;j<idSize;j++)coder.id=(coder.id<<8)|b(in);
            // Commons Compress applies the full memory limit to EACH stacked decoder.
            // Permit one stateful compressor per Folder (including encoded headers),
            // while retaining COPY, AES and the small BCJ/Delta filters around it.
            if((coder.id==0x21||coder.id==0x030101||coder.id==0x040108||coder.id==0x040202)
                    &&++compressionCoders>1)
                throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 同一编码块包含多个压缩解码器，超过首版字典预算策略。");
            if((flags&16)!=0&&(number(in)!=1||number(in)!=1))throw fail(ErrorCode.UNSUPPORTED,"首版不支持 7z 多输入编码器。");
            long propertySize=(flags&32)==0?0:number(in);if(propertySize>64)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 编码器属性过长。");int length=(int)propertySize;coder.properties=new byte[length];for(int j=0;j<length;j++)coder.properties[j]=(byte)b(in);
            properties(coder);f.coders.add(coder);
        }
        for(int i=0;i<coders-1;i++){if(number(in)>=coders||number(in)>=coders)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 编码链连接无效。");}
        return f;
    }
    private Streams streams(ByteBuffer in)throws IOException{
        Streams s=new Streams();boolean allSubCrc=false;int id=b(in);
        if(id==6){s.offset=number(in);int n=count(in);s.sizes=new long[n];expect(in,9);for(int i=0;i<n;i++)s.sizes[i]=number(in);id=b(in);if(id==10){crc(in,n);id=b(in);}if(id!=0)throw fail(ErrorCode.UNSUPPORTED,"7z 压缩流属性不受支持。");id=b(in);}
        if(id==7){expect(in,11);int n=count(in);if(b(in)!=0)throw fail(ErrorCode.UNSUPPORTED,"不支持外部 7z 目录。");for(int i=0;i<n;i++)s.folders.add(folder(in));expect(in,12);
            for(Folder f:s.folders)for(int i=0;i<f.coders.size();i++)f.unpack=number(in);
            id=b(in);if(id==10){int all=b(in),bits=0;for(int i=0;i<n;i++){if(all==0&&(i&7)==0)bits=b(in);s.folders.get(i).crc=all!=0||(bits&(128>>(i&7)))!=0;}for(Folder f:s.folders)if(f.crc)skip(in,4);id=b(in);}
            if(id!=0)throw fail(ErrorCode.UNSUPPORTED,"7z 解码流属性不受支持。");id=b(in);
        }
        if(id==8){id=b(in);if(id==13){long total=0;for(Folder f:s.folders){f.sub=count(in);total+=f.sub;if(total>c.limits.maxEntries)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 固实条目数超限。");}id=b(in);}
            if(id==9){for(Folder f:s.folders)for(int i=0;i<f.sub-1;i++)number(in);id=b(in);}
            if(id==10){int n=0;for(Folder f:s.folders)if(f.sub!=1||!f.crc)n+=f.sub;allSubCrc=crc(in,n);id=b(in);}
            if(id!=0)throw fail(ErrorCode.UNSUPPORTED,"7z 子流属性不受支持。");id=b(in);
        }
        if(id!=0)throw fail(ErrorCode.UNSUPPORTED,"7z 流描述缺少结束标记。");
        for(Folder f:s.folders)if(f.unpack>0&&!f.crc&&!allSubCrc)throw fail(ErrorCode.UNSUPPORTED,"7z 数据流缺少完整 CRC 校验。");
        return s;
    }
    private void header(ByteBuffer in,boolean decoded)throws IOException{
        int id=b(in);
        if(id==0x17){
            if(decoded)throw fail(ErrorCode.UNSUPPORTED,"不支持递归编码的 7z 文件头。");Streams s=streams(in);
            if(s.folders.size()!=1||s.sizes.length!=1||s.folders.get(0).coders.size()!=1)throw fail(ErrorCode.UNSUPPORTED,"7z 压缩文件头编码链暂不支持。");
            Folder f=s.folders.get(0);Coder coder=f.coders.get(0);
            if(coder.id==0x06f10701L)throw fail(ErrorCode.UNSUPPORTED,"首版不支持加密文件名的 7z，请使用内容加密模式。");
            if(f.unpack>c.limits.maxMetadataBytes||f.unpack>Integer.MAX_VALUE)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 解压后的文件头超过预算。");
            if(s.offset>file.length()-32||s.sizes[0]>file.length()-32-s.offset)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 压缩文件头范围无效。");
            file.seek(32+s.offset);InputStream input=new InputStream(){long left=s.sizes[0];public int read()throws IOException{check(c);if(left==0)return -1;int n=file.read();if(n>=0)left--;return n;}public int read(byte[] b,int o,int len)throws IOException{check(c);if(left==0)return -1;int n=file.read(b,o,(int)Math.min(len,left));if(n>0)left-=n;return n;}};
            if(coder.id==0x21){int p=coder.properties[0]&255;input=new LZMA2InputStream(input,(int)((long)(2|(p&1))<<((p/2)+11)));}
            else if(coder.id==0x030101){int dict=ByteBuffer.wrap(coder.properties,1,4).order(ByteOrder.LITTLE_ENDIAN).getInt();LZMAInputStream lzma=new LZMAInputStream(input,f.unpack,coder.properties[0],dict);lzma.enableRelaxedEndCondition();input=lzma;}
            else if(coder.id!=0)throw fail(ErrorCode.UNSUPPORTED,"首版仅支持 LZMA/LZMA2/未压缩的 7z 文件头。");
            byte[] header=new byte[(int)f.unpack];try(InputStream decoder=input){int p=0,n;while(p<header.length){check(c);n=decoder.read(header,p,header.length-p);if(n<0)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 压缩文件头截断。");p+=n;}if(decoder.read()!=-1)throw fail(ErrorCode.LIMIT_EXCEEDED,"7z 文件头展开量超过声明。");}
            header(ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN),true);return;
        }
        if(id!=1)throw fail(ErrorCode.UNSUPPORTED,"7z 文件头类型不受支持。");
        id=b(in);
        if(id==2){while((id=b(in))!=0)skip(in,number(in));id=b(in);}
        if(id==3)throw fail(ErrorCode.UNSUPPORTED,"首版不支持 7z 外部附加目录流。");
        if(id==4){streams(in);id=b(in);}
        if(id==5){count(in);while((id=b(in))!=0){long size=number(in);skip(in,size);}id=b(in);}
        if(id!=0)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 文件头缺少结束标记。");
    }
}
