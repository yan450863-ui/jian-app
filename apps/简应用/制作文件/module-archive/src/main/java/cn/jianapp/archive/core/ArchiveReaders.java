// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive.core;

import static cn.jianapp.archive.core.ArchiveEngine.*;
import static cn.jianapp.archive.core.ArchivePaths.*;
import java.io.*;
import java.util.*;
import java.util.zip.CRC32;
import com.github.junrar.Archive;
import com.github.junrar.ArchiveOptions;
import com.github.junrar.rarfile.*;
import com.github.junrar.rarfile.rar5.Rar5MainHeader;
import com.github.junrar.volume.FileVolume;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.FileHeader;
import net.lingala.zip4j.model.enums.CompressionMethod;
import net.lingala.zip4j.model.enums.EncryptionMethod;
import org.apache.commons.compress.archivers.sevenz.*;

abstract class ArchiveReaders implements AutoCloseable {
    final Control control; final Format format; final Names names;
    ArchiveReaders(Control c,Format f){control=c;format=f;names=new Names(c);}
    abstract void read(int ordinal,OutputStream out)throws Exception;
    public abstract void close()throws IOException;
    Catalog catalog(){boolean encrypted=false;for(Entry e:names.entries)encrypted|=e.encrypted;return new Catalog(format,names.entries,names.total(),encrypted);}
    static ArchiveReaders open(File file,char[] password,Control c)throws Exception{
        Format format=ArchivePreflight.scan(file,c);
        switch(format){case ZIP:return new Zip(file,password,c);case SEVEN_Z:return new Seven(file,password,c);default:return new Rar(file,c);}
    }
    static void copy(InputStream input,OutputStream output,Control c)throws IOException{
        byte[] buffer=new byte[32768];int n;
        while(true){check(c);n=input.read(buffer);if(n<0)break;if(n>0)output.write(buffer,0,n);}
        check(c);
    }
    static void type(int mode,boolean directory)throws IOException{
        int kind=mode&0170000;
        if(kind!=0 && kind!=(directory?0040000:0100000))throw fail(ErrorCode.UNSAFE_PATH,"归档包含链接或特殊文件条目。");
    }
    private static final class Zip extends ArchiveReaders {
        final ZipFile zip; final List<FileHeader> headers;final boolean hasPassword;
        Zip(File file,char[] password,Control c)throws Exception{
            super(c,Format.ZIP);zip=new ZipFile(file,password);hasPassword=password!=null;
            try{
                if(c.zipCharset!=null)zip.setCharset(c.zipCharset);
                if(zip.isSplitArchive())throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 ZIP。");
                headers=zip.getFileHeaders();
                for(FileHeader h:headers){
                    check(c);byte[] attrs=h.getExternalFileAttributes();
                    if(attrs!=null&&attrs.length>=4){type((attrs[2]&255)|((attrs[3]&255)<<8),h.isDirectory());if((attrs[0]&8)!=0)throw fail(ErrorCode.UNSAFE_PATH,"ZIP 包含卷标特殊条目。");}
                    if(h.getCompressionMethod()!=CompressionMethod.STORE&&h.getCompressionMethod()!=CompressionMethod.DEFLATE&&h.getCompressionMethod()!=CompressionMethod.AES_INTERNAL_ONLY)
                        throw fail(ErrorCode.UNSUPPORTED,"首版 ZIP 仅支持 Store、Deflate 及其 AES 版本。");
                    if(h.getEncryptionMethod()!=EncryptionMethod.NONE&&h.getEncryptionMethod()!=EncryptionMethod.AES&&h.getEncryptionMethod()!=EncryptionMethod.ZIP_STANDARD)
                        throw fail(ErrorCode.UNSUPPORTED,"ZIP 使用未支持的加密方式。");
                    if(h.getCompressedSize()<0||h.getCompressedSize()>file.length())throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"ZIP 压缩数据大小无效。");
                    names.add(h.getFileName(),h.isDirectory(),h.getUncompressedSize(),h.isEncrypted());
                }
            }catch(Exception|Error e){try{zip.close();}catch(IOException x){e.addSuppressed(x);}throw e;}
        }
        void read(int i,OutputStream out)throws Exception{
            FileHeader h=headers.get(i);
            if(h.isEncrypted()&&!hasPassword)throw fail(ErrorCode.PASSWORD_REQUIRED,"此 ZIP 需要密码。");
            CRC32 crc=new CRC32();
            try(InputStream input=zip.getInputStream(h)){copy(input,new OutputStream(){
                public void write(int b)throws IOException{out.write(b);crc.update(b);}
                public void write(byte[] b,int off,int len)throws IOException{out.write(b,off,len);crc.update(b,off,len);}
            },control);}
            boolean aes2=h.getAesExtraDataRecord()!=null&&h.getAesExtraDataRecord().getAesVersion()==net.lingala.zip4j.model.enums.AesVersion.TWO;
            if(!aes2&&crc.getValue()!=h.getCrc())throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"ZIP 中央目录 CRC 与正文不一致。");
        }
        public void close()throws IOException{zip.close();}
    }
    private static final class Seven extends ArchiveReaders {
        final SevenZFile seven; int next;
        Seven(File file,char[] password,Control c)throws Exception{
            super(c,Format.SEVEN_Z);
            seven=SevenZFile.builder().setFile(file).setPassword(password).setMaxMemoryLimitKiB(c.limits.dictionaryKiB).setTryToRecoverBrokenArchives(false).get();
            try{
                for(SevenZArchiveEntry e:seven.getEntries()){
                    check(c);if(e.isAntiItem())throw fail(ErrorCode.UNSUPPORTED,"不支持 7z 删除标记条目。");
                    if(e.getHasWindowsAttributes()){
                        int attr=e.getWindowsAttributes();if((attr&0x400)!=0)throw fail(ErrorCode.UNSAFE_PATH,"7z 包含重解析点。");type(attr>>>16,e.isDirectory());
                    }
                    boolean encrypted=false;
                    if(e.getContentMethods()!=null)for(SevenZMethodConfiguration method:e.getContentMethods())encrypted|=method.getMethod()==SevenZMethod.AES256SHA256;
                    names.add(e.getName(),e.isDirectory(),e.getSize(),encrypted);
                }
            }catch(Exception|Error e){try{seven.close();}catch(IOException x){e.addSuppressed(x);}throw e;}
        }
        void read(int i,OutputStream out)throws Exception{
            if(i!=next++)throw fail(ErrorCode.INVALID_INPUT,"7z 条目必须顺序读取。");
            check(control);SevenZArchiveEntry e=seven.getNextEntry();if(e==null)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 条目缺失。");
            String n=name(e.getName(),e.isDirectory(),control);if(!n.equals(names.entries.get(i).name))throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"7z 条目顺序异常。");
            copy(new InputStream(){public int read()throws IOException{return seven.read();}public int read(byte[] b,int off,int len)throws IOException{return seven.read(b,off,len);}},out,control);
        }
        public void close()throws IOException{seven.close();}
    }
    private static final class Rar extends ArchiveReaders {
        final Archive rar;final List<com.github.junrar.rarfile.FileHeader> headers;
        Rar(File file,Control c)throws Exception{
            super(c,Format.RAR);
            // Never pass a password: avoids junrar's process-wide RAR5 password/KDF cache.
            rar=new Archive((archive,last)->{check(c);if(last!=null)throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR。");return new FileVolume(archive,file);},
                    ArchiveOptions.builder().maxDictionarySize((long)c.limits.dictionaryKiB*1024).build());
            try{
                if(rar.isEncrypted()||rar.isPasswordProtected())throw fail(ErrorCode.UNSUPPORTED,"首版不支持加密 RAR。");
                if(rar.hasBrokenHeaders())throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"RAR 存在损坏文件头，不返回不完整目录。");
                if(rar.getMainHeader()!=null&&rar.getMainHeader().isMultiVolume())throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR。");
                for(BaseBlock h:rar.getHeaders())if(h instanceof Rar5MainHeader&&((Rar5MainHeader)h).isVolume())throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR。");
                headers=rar.getFileHeaders();
                for(com.github.junrar.rarfile.FileHeader h:headers){
                    check(c);if(h.isEncrypted())throw fail(ErrorCode.UNSUPPORTED,"首版不支持加密 RAR 条目。");
                    if(h.isSplitBefore()||h.isSplitAfter())throw fail(ErrorCode.UNSUPPORTED,"首版不支持分卷 RAR 条目。");
                    if(!h.isDirectory()&&!h.hasFileCrc()&&h.getHashType()==null)throw fail(ErrorCode.UNSUPPORTED,"RAR 条目缺少可验证的完整性校验。");
                    if(h.getRedirection()!=null)throw fail(ErrorCode.UNSAFE_PATH,"RAR 包含链接或重定向条目。");
                    if(h.getHostOS()==HostSystem.unix)type(h.getFileAttr(),h.isDirectory());
                    else if((h.getFileAttr()&0x400)!=0)throw fail(ErrorCode.UNSAFE_PATH,"RAR 包含重解析点。");
                    // RAR conventionally uses DOS separators; validate after translating them.
                    names.add(h.getFileName().replace('\\','/'),h.isDirectory(),h.isUnpSizeUnknown()?-1:h.getFullUnpackSize(),false);
                }
            }catch(Exception|Error e){try{rar.close();}catch(IOException x){e.addSuppressed(x);}throw e;}
        }
        void read(int i,OutputStream out)throws Exception{check(control);if(!headers.get(i).isDirectory())rar.extractFile(headers.get(i),out);check(control);}
        public void close()throws IOException{rar.close();}
    }
}
