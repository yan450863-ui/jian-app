// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;
import cn.jianapp.contract.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Cross-process task files. The run lock spans every reader and native engine operation. */
final class PdfTaskStore {
    static final long MAX_INPUT=100L*1024*1024, MAX_OUTPUT=256L*1024*1024, MAX_TOTAL=1024L*1024*1024;
    final File root;
    static final class Record {
        final String id, input, format; final long created;
        TaskState state=TaskState.ACCEPTED; ErrorCode error=ErrorCode.OK;
        String message="等待转换"; boolean deleted;
        Record(String id,String input,String format,long created){this.id=id;this.input=input;this.format=format;this.created=created;}
        TaskUpdate update(Context context){Map<String,String> result=new LinkedHashMap<>();if(state==TaskState.COMPLETED&&!deleted){
            result.put("uri",new android.net.Uri.Builder().scheme("content").authority(context.getPackageName()+".pdf.tasks").appendPath(id).build().toString());result.put("mimeType","application/pdf");result.put("fileName","转换结果.pdf");}
            return new TaskUpdate(state,state==TaskState.COMPLETED?100:-1,error,message,id,result);}
    }
    static final class Lease implements AutoCloseable {
        final RandomAccessFile file; final FileLock lock;
        Lease(RandomAccessFile file,FileLock lock){this.file=file;this.lock=lock;}
        public void close(){try{lock.release();}catch(IOException ignored){}try{file.close();}catch(IOException ignored){}}
    }
    PdfTaskStore(Context context){try{root=new File(context.getNoBackupFilesDir().getCanonicalFile(),"pdf-tasks-v1");if(!root.isDirectory()&&!root.mkdirs())throw new IOException();if(!root.getCanonicalFile().equals(root.getAbsoluteFile()))throw new IOException();}catch(IOException e){throw new IllegalStateException("PDF task storage unavailable");}}
    static boolean validId(String id){return id!=null&&id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");}
    File directory(String id)throws IOException{if(!validId(id))throw new IOException();File dir=new File(root,id);if(!dir.getCanonicalFile().equals(dir.getAbsoluteFile()))throw new IOException();if(!dir.isDirectory()&&!dir.mkdir())throw new IOException();return dir;}
    File file(String id,String name)throws IOException{File path=new File(directory(id),name);if(!path.getCanonicalFile().equals(path.getAbsoluteFile()))throw new IOException();return path;}
    Lease lock(String id)throws IOException{
        RandomAccessFile file=new RandomAccessFile(file(id,"run.lock"),"rw");
        try{FileLock lock=file.getChannel().tryLock();if(lock==null){file.close();return null;}return new Lease(file,lock);}
        catch(OverlappingFileLockException busy){file.close();return null;}catch(IOException failure){file.close();throw failure;}
    }
    Record read(String id)throws IOException{
        try(InputStream in=new AtomicFile(file(id,"record.json")).openRead();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[2048];int n;while((n=in.read(b))!=-1){if(out.size()+n>32768)throw new IOException();out.write(b,0,n);}
            JSONObject j=new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
            if(!id.equals(j.getString("id")))throw new IOException();String format=j.getString("format");if(!format.equals("doc")&&!format.equals("docx"))throw new IOException();
            Record r=new Record(id,j.getString("input"),format,j.getLong("created"));r.state=TaskState.valueOf(j.getString("state"));r.error=ErrorCode.valueOf(j.getString("error"));r.message=j.getString("message");r.deleted=j.optBoolean("deleted");
            if(r.message.length()>256)throw new IOException();new TaskUpdate(r.state,-1,r.error,r.message,id,null);return r;
        }catch(Exception invalid){throw new IOException("PDF task record unavailable",invalid);}
    }
    void write(Record r)throws IOException{
        AtomicFile file=new AtomicFile(file(r.id,"record.json"));FileOutputStream stream=null;
        try{JSONObject j=new JSONObject().put("id",r.id).put("input",r.input).put("format",r.format).put("created",r.created).put("state",r.state.name()).put("error",r.error.name()).put("message",r.message).put("deleted",r.deleted);
            byte[] bytes=j.toString().getBytes(StandardCharsets.UTF_8);if(bytes.length>32768)throw new IOException();stream=file.startWrite();stream.write(bytes);file.finishWrite(stream);
        }catch(Exception failure){if(stream!=null)file.failWrite(stream);throw new IOException("Cannot persist PDF state",failure);}
    }
    List<String> ids()throws IOException{File[] files=root.listFiles();if(files==null||files.length>128)throw new IOException();List<String> ids=new ArrayList<>();for(File f:files){if(!validId(f.getName())||!f.isDirectory())throw new IOException();ids.add(f.getName());}return ids;}
    boolean cancelled(String id)throws IOException{return file(id,"cancel").isFile();}
    void cancel(String id)throws IOException{File marker=file(id,"cancel");if(!marker.isFile()&&!marker.createNewFile())throw new IOException();}
    void terminal(Record r,TaskState state,ErrorCode error,String message)throws IOException{r.state=state;r.error=error;r.message=message;write(r);}
    long outputs()throws IOException{long total=0;for(String id:ids()){File f=file(id,"result.pdf");if(f.isFile())total=Math.addExact(total,f.length());}return total;}
    boolean withinOutputBudget(String id)throws IOException{
        File dir=directory(id);if(dir.getUsableSpace()<16L*1024*1024)return false;
        File[] files=dir.listFiles();if(files==null)return false;
        long transientBytes=0;
        for(File file:files)if(file.getName().endsWith(".pdf")&&!file.getName().equals("result.pdf")){
            if(!file.getCanonicalFile().equals(file.getAbsoluteFile())||!file.isFile()||file.length()>MAX_OUTPUT)return false;
            transientBytes=Math.addExact(transientBytes,file.length());
        }
        return transientBytes<=MAX_OUTPUT&&outputs()+transientBytes<=MAX_TOTAL;
    }
    void cleanup(Record r)throws IOException{
        // Fixed files in our UUID directory only. Called under run lock after all readers stop.
        Files.deleteIfExists(file(r.id,"input.doc").toPath());Files.deleteIfExists(file(r.id,"input.docx").toPath());Files.deleteIfExists(file(r.id,"partial.pdf").toPath());
        if(r.state!=TaskState.COMPLETED)Files.deleteIfExists(file(r.id,"result.pdf").toPath());
        File[] leftovers=directory(r.id).listFiles();if(leftovers!=null)for(File f:leftovers)if(f.getName().matches("jian-pdf-[A-Za-z0-9-]+\\.pdf")&&f.getCanonicalFile().equals(f.getAbsoluteFile()))Files.deleteIfExists(f.toPath());
    }
}
