// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive.core;

import static cn.jianapp.archive.core.ArchiveEngine.*;
import static cn.jianapp.archive.core.ArchivePaths.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;
import net.lingala.zip4j.io.outputstream.ZipOutputStream;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.*;
import org.apache.commons.compress.archivers.sevenz.*;
import org.tukaani.xz.LZMA2Options;

final class ArchiveOperations {
    static Catalog inspect(File file,char[] supplied,Control c)throws ArchiveException{
        char[] password=password(supplied);try{
            Stamp stamp=regular(file,c,true);
            try(ArchiveReaders reader=ArchiveReaders.open(file,password,c)){Catalog result=reader.catalog();stamp.verify(c);return result;}
        }catch(Exception e){throw translated(e,c);}catch(OutOfMemoryError e){throw exhausted(e);}finally{wipe(password);}
    }
    static Extraction extract(File file,File destination,char[] supplied,Control c,Progress p)throws ArchiveException{
        char[] password=password(supplied);List<Path> created=new ArrayList<>();
        try{
            Stamp stamp=regular(file,c,true);Path root=newOutput(destination,c);Meter meter=new Meter(c,p);
            try(ArchiveReaders reader=ArchiveReaders.open(file,password,c)){
                meter.total=reader.names.total();meter.event(Phase.SCANNING,"",true);
                Files.createDirectory(root);created.add(root);List<Output> outputs=new ArrayList<>();Set<String> dirs=new HashSet<>();
                for(int i=0;i<reader.names.entries.size();i++){
                    check(c);Entry entry=reader.names.entries.get(i);Path target=root.resolve(entry.name).normalize();
                    if(!target.startsWith(root)||target.equals(root))throw fail(ErrorCode.UNSAFE_PATH,"解压目标超出任务目录。");
                    mkdirs(root,entry.directory?target:target.getParent(),dirs,outputs,created,c);
                    if(entry.directory){CountSink sink=new CountSink(new NullOutput(),0,meter,entry.name,Phase.READING);reader.read(i,sink);sink.finish();}
                    else{
                        try(OutputStream out=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                            created.add(target);CountSink sink=new CountSink(out,entry.size,meter,entry.name,Phase.READING);reader.read(i,sink);sink.finish();outputs.add(new Output(entry.name,target.toFile(),false,sink.count));
                        }
                    }
                    meter.entries++;meter.event(Phase.READING,entry.name,true);
                }
                stamp.verify(c);check(c);return new Extraction(root.toFile(),outputs,meter.done);
            }
        }catch(Exception e){ArchiveException x=translated(e,c);cleanup(created,x);throw x;}
        catch(OutOfMemoryError e){ArchiveException x=exhausted(e);cleanup(created,x);throw x;}finally{wipe(password);}
    }
    static File create(List<Source> sources,File destination,Format format,char[] supplied,Control c,Progress p)throws ArchiveException{
        char[] password=password(supplied);List<Path> created=new ArrayList<>();
        try{
            check(c);if(format!=Format.ZIP&&format!=Format.SEVEN_Z)throw fail(ErrorCode.UNSUPPORTED,"只能创建 ZIP 或 7z，RAR 仅支持读取。");
            if(sources==null||sources.isEmpty())throw fail(ErrorCode.INVALID_INPUT,"请选择要压缩的文件或目录。");
            Path target=newOutput(destination,c);Names names=new Names(c);List<Item> items=new ArrayList<>();Set<Path> visited=new HashSet<>();Meter meter=new Meter(c,p);
            for(Source source:sources){
                check(c);if(source==null)throw fail(ErrorCode.INVALID_INPUT,"来源文件无效。");Path path=controlled(source.file,c);
                if(target.startsWith(path))throw fail(ErrorCode.UNSAFE_PATH,"输出不能位于来源目录内或覆盖来源文件。");
                scanSource(path,source.name,items,names,visited,c,meter);
            }
            meter.total=names.declared;
            // CREATE_NEW ensures existing destination/source files cannot be truncated.
            SeekableByteChannel channel=Files.newByteChannel(target,EnumSet.of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,StandardOpenOption.READ));created.add(target);
            try(SeekableByteChannel bounded=new LimitedChannel(channel,c)){
                if(format==Format.ZIP)writeZip(bounded,items,password,c,meter);
                else writeSeven(bounded,items,password,c,meter);
            }
            for(Item item:items)if(item.stamp!=null)item.stamp.verify(c);
            // Read back each entry to EOF, checking CRC/authentication and exact source SHA-256.
            meter.done=0;meter.entries=0;meter.event(Phase.VERIFYING,"",true);
            try(ArchiveReaders reader=ArchiveReaders.open(target.toFile(),password,c)){
                if(reader.names.entries.size()!=items.size())throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"新归档条目数校验失败。");
                for(int i=0;i<items.size();i++){
                    Item expected=items.get(i);Entry actual=reader.names.entries.get(i);
                    if(!actual.name.equals(expected.name)||actual.directory!=expected.dir)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"新归档条目映射校验失败。");
                    CountSink sink=new CountSink(new NullOutput(),expected.size,meter,expected.name,Phase.VERIFYING);reader.read(i,sink);sink.finish();
                    if(!expected.dir&&!Arrays.equals(expected.digest,sink.digest.digest()))throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"新归档正文校验失败。");
                    meter.entries++;meter.event(Phase.VERIFYING,expected.name,true);
                }
            }
            for(Item item:items)if(item.stamp!=null)item.stamp.verify(c);
            check(c);return target.toFile();
        }catch(Exception e){ArchiveException x=translated(e,c);cleanup(created,x);throw x;}
        catch(OutOfMemoryError e){ArchiveException x=exhausted(e);cleanup(created,x);throw x;}finally{wipe(password);}
    }
    private static void mkdirs(Path root,Path end,Set<String> dirs,List<Output> outputs,List<Path> created,Control c)throws IOException{
        Path walk=root;for(Path part:root.relativize(end)){
            if(part.toString().isEmpty())continue;walk=walk.resolve(part);String name=root.relativize(walk).toString().replace(File.separatorChar,'/');
            if(dirs.add(name)){check(c);Files.createDirectory(walk);created.add(walk);outputs.add(new Output(name,walk.toFile(),true,0));}
        }
    }
    private static final class Item {
        final Path path;final String name;final boolean dir;final long size;final Stamp stamp;byte[] digest;
        Item(Path p,String n,boolean d,long s,Stamp stamp){path=p;name=n;dir=d;size=s;this.stamp=stamp;}
    }
    private static void scanSource(Path path,String raw,List<Item> items,Names names,Set<Path> visited,Control c,Meter m)throws IOException{
        check(c);controlled(path.toFile(),c);
        if(!visited.add(path))throw fail(ErrorCode.DUPLICATE_ENTRY,"重复选择了来源文件或其父目录。");
        BasicFileAttributes a=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isDirectory()&&!a.isRegularFile())throw fail(ErrorCode.UNSAFE_PATH,"来源包含链接或特殊文件。");
        String n=names.add(raw,a.isDirectory(),a.isDirectory()?0:a.size(),false);
        items.add(new Item(path,n,a.isDirectory(),a.isDirectory()?0:a.size(),a.isDirectory()?null:new Stamp(path,a)));m.event(Phase.SCANNING,n,false);
        if(a.isDirectory()){
            List<Path> children=new ArrayList<>();try(DirectoryStream<Path> stream=Files.newDirectoryStream(path)){for(Path child:stream){check(c);if(children.size()+items.size()>=c.limits.maxEntries)throw fail(ErrorCode.LIMIT_EXCEEDED,"来源条目数超过预算。");children.add(child);}}
            children.sort(Comparator.comparing(x->x.getFileName().toString()));
            for(Path child:children)scanSource(child,n+"/"+child.getFileName(),items,names,visited,c,m);
        }
    }
    private static void writeZip(SeekableByteChannel channel,List<Item> items,char[] password,Control c,Meter meter)throws Exception{
        try(ZipOutputStream zip=new ZipOutputStream(new ChannelOutput(channel),password,c.zipCharset)){
            for(Item item:items){
                check(c);ZipParameters parameters=new ZipParameters();parameters.setFileNameInZip(item.name+(item.dir?"/":""));parameters.setEntrySize(item.size);
                parameters.setCompressionMethod(item.dir?CompressionMethod.STORE:CompressionMethod.DEFLATE);parameters.setCompressionLevel(CompressionLevel.NORMAL);
                if(password!=null&&!item.dir){parameters.setEncryptFiles(true);parameters.setEncryptionMethod(EncryptionMethod.AES);parameters.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256);}
                zip.putNextEntry(parameters);writeItem(item,zip,c,meter);zip.closeEntry();meter.entries++;meter.event(Phase.WRITING,item.name,true);
            }
        }
    }
    private static void writeSeven(SeekableByteChannel channel,List<Item> items,char[] password,Control c,Meter meter)throws Exception{
        LZMA2Options options=new LZMA2Options(3);options.setDictSize((int)Math.min(1<<20,Math.max(4096,(long)c.limits.dictionaryKiB*1024/8)));
        if(options.getEncoderMemoryUsage()>c.limits.dictionaryKiB)throw fail(ErrorCode.LIMIT_EXCEEDED,"字典预算不足以创建 7z。");
        try(SevenZOutputFile seven=new SevenZOutputFile(channel,password)){
            seven.setContentMethods(Collections.singletonList(new SevenZMethodConfiguration(SevenZMethod.LZMA2,options)));
            for(Item item:items){
                check(c);SevenZArchiveEntry entry=new SevenZArchiveEntry();entry.setName(item.name);entry.setDirectory(item.dir);entry.setSize(item.size);seven.putArchiveEntry(entry);
                writeItem(item,new OutputStream(){public void write(int b)throws IOException{seven.write(b);}public void write(byte[] b,int off,int len)throws IOException{seven.write(b,off,len);}},c,meter);
                seven.closeArchiveEntry();meter.entries++;meter.event(Phase.WRITING,item.name,true);
            }
        }
    }
    private static void writeItem(Item item,OutputStream out,Control c,Meter meter)throws Exception{
        if(item.dir)return;item.stamp.verify(c);CountSink sink=new CountSink(out,item.size,meter,item.name,Phase.WRITING);
        try(InputStream input=Files.newInputStream(item.path,LinkOption.NOFOLLOW_LINKS)){ArchiveReaders.copy(input,sink,c);}
        sink.finish();item.digest=sink.digest.digest();item.stamp.verify(c);
    }
    private static final class Meter {
        final Control c;final Progress progress;long done,total=-1,last;int entries;
        Meter(Control c,Progress p){this.c=c;progress=p==null?Progress.NONE:p;}
        void event(Phase phase,String name,boolean force)throws IOException{check(c);long now=System.nanoTime();if(force||now-last>100_000_000L){last=now;progress.onProgress(phase,name,done,total,entries);check(c);}}
    }
    private static final class CountSink extends OutputStream {
        final OutputStream out;final long declared;final Meter m;final String name;final Phase phase;final MessageDigest digest;long count;
        CountSink(OutputStream out,long declared,Meter m,String name,Phase phase)throws Exception{this.out=out;this.declared=declared;this.m=m;this.name=name;this.phase=phase;digest=MessageDigest.getInstance("SHA-256");}
        public void write(int b)throws IOException{byte[] one={(byte)b};write(one,0,1);}
        public void write(byte[] b,int off,int len)throws IOException{
            check(m.c);if(len<0||len>m.c.limits.maxEntryBytes-count||len>m.c.limits.maxExpandedBytes-m.done||declared>=0&&len>declared-count)
                throw fail(ErrorCode.LIMIT_EXCEEDED,"条目实际输出超过声明或本次任务预算。");
            out.write(b,off,len);digest.update(b,off,len);count+=len;m.done+=len;m.event(phase,name,false);
        }
        void finish()throws IOException{check(m.c);if(declared>=0&&count!=declared)throw fail(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"条目正文长度与声明不一致。");}
    }
    private static final class NullOutput extends OutputStream {public void write(int b){}public void write(byte[] b,int off,int len){}}
    private static final class ChannelOutput extends OutputStream {
        final SeekableByteChannel channel;ChannelOutput(SeekableByteChannel c){channel=c;}
        public void write(int b)throws IOException{write(new byte[]{(byte)b},0,1);}
        public void write(byte[] b,int off,int len)throws IOException{ByteBuffer buffer=ByteBuffer.wrap(b,off,len);while(buffer.hasRemaining())channel.write(buffer);}
        public void close(){} // Owner closes after the container footer is written.
    }
    private static final class LimitedChannel implements SeekableByteChannel {
        final SeekableByteChannel delegate;final Control c;LimitedChannel(SeekableByteChannel d,Control c){delegate=d;this.c=c;}
        public int write(ByteBuffer b)throws IOException{check(c);if(b.remaining()>c.limits.maxArchiveBytes-position())throw fail(ErrorCode.LIMIT_EXCEEDED,"新归档超过压缩文件预算。");return delegate.write(b);}
        public int read(ByteBuffer b)throws IOException{check(c);return delegate.read(b);}public long position()throws IOException{return delegate.position();}
        public SeekableByteChannel position(long p)throws IOException{check(c);if(p<0||p>c.limits.maxArchiveBytes)throw fail(ErrorCode.LIMIT_EXCEEDED,"归档输出偏移超限。");delegate.position(p);return this;}
        public long size()throws IOException{return delegate.size();}public SeekableByteChannel truncate(long s)throws IOException{delegate.truncate(s);return this;}
        public boolean isOpen(){return delegate.isOpen();}public void close()throws IOException{delegate.close();}
    }
    private static char[] password(char[] chars){return chars==null||chars.length==0?null:chars.clone();}
    private static void wipe(char[] chars){if(chars!=null)Arrays.fill(chars,'\0');}
    private static ArchiveException exhausted(OutOfMemoryError e){return new ArchiveException(ErrorCode.LIMIT_EXCEEDED,"可用内存不足，已停止归档操作；请关闭其他任务后重试。",e);}
    private static ArchiveException translated(Exception e,Control c){
        for(Throwable t=e;t!=null;t=t.getCause())if(t instanceof ArchiveException)return (ArchiveException)t;
        if(c!=null&&c.isCancelled())return new ArchiveException(ErrorCode.CANCELLED,"已取消归档操作。",e);
        String type=e.getClass().getSimpleName();
        if(type.contains("MemoryLimit")||type.contains("UnsupportedDictionarySize"))return new ArchiveException(ErrorCode.LIMIT_EXCEEDED,"归档解码需要的字典或元数据内存超过预算。",e);
        if(type.contains("PasswordRequired"))return new ArchiveException(ErrorCode.PASSWORD_REQUIRED,"此归档需要密码。",e);
        if(e instanceof net.lingala.zip4j.exception.ZipException){net.lingala.zip4j.exception.ZipException z=(net.lingala.zip4j.exception.ZipException)e;if(z.getType()==net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD)return new ArchiveException(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"密码错误或加密内容已损坏。",e);}
        if(e instanceof FileAlreadyExistsException)return new ArchiveException(ErrorCode.OUTPUT_EXISTS,"输出已存在，请选择新名称。",e);
        if(e instanceof IOException||e instanceof com.github.junrar.exception.RarException)return new ArchiveException(ErrorCode.INVALID_PASSWORD_OR_CORRUPT,"归档读取或写入失败：文件可能损坏、密码错误、空间不足或使用了未支持的方法。",e);
        return new ArchiveException(ErrorCode.IO_ERROR,"归档操作失败，来源文件保持不变。",e);
    }
}
