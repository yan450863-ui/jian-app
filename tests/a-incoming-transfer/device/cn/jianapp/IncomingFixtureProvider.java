package cn.jianapp;

import android.content.pm.ProviderInfo;
import android.database.*;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Test APK only. Independent UID, synthetic files, explicit tree grants through fixture Activity. */
public final class IncomingFixtureProvider extends DocumentsProvider {
    public static final String AUTHORITY="cn.jianapp.incoming.fixture";
    static final byte[] DATA="A-incoming-verified-复制移动\n".getBytes(StandardCharsets.UTF_8);
    private File root;
    @Override public boolean onCreate(){root=new File(getContext().getCacheDir(),"a-incoming-fixtures");root.mkdirs();return true;}
    private File file(String id)throws FileNotFoundException{
        if("root".equals(id))return root;
        if(!id.matches("[a-z0-9_-]+(/[a-zA-Z0-9_.-]+)*"))throw new FileNotFoundException("Invalid synthetic id");
        try{File file=new File(root,id).getCanonicalFile();if(!file.getPath().startsWith(root.getCanonicalPath()+File.separator))throw new IOException();return file;}catch(IOException e){throw new FileNotFoundException();}
    }
    @Override public Cursor queryRoots(String[] projection){String[] columns=projection==null?new String[]{DocumentsContract.Root.COLUMN_ROOT_ID,DocumentsContract.Root.COLUMN_DOCUMENT_ID,DocumentsContract.Root.COLUMN_TITLE,DocumentsContract.Root.COLUMN_FLAGS}:projection;MatrixCursor c=new MatrixCursor(columns);Object[] row=new Object[columns.length];for(int i=0;i<columns.length;i++){String name=columns[i];row[i]=name.equals(DocumentsContract.Root.COLUMN_ROOT_ID)||name.equals(DocumentsContract.Root.COLUMN_DOCUMENT_ID)?"root":name.equals(DocumentsContract.Root.COLUMN_TITLE)?"A Incoming fixtures":name.equals(DocumentsContract.Root.COLUMN_FLAGS)?DocumentsContract.Root.FLAG_SUPPORTS_CREATE|DocumentsContract.Root.FLAG_LOCAL_ONLY|DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD:name.equals(DocumentsContract.Root.COLUMN_AVAILABLE_BYTES)?root.getUsableSpace():name.equals(DocumentsContract.Root.COLUMN_MIME_TYPES)?"*/*":null;}c.addRow(row);return c;}
    private static final String[] COL={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_FLAGS,DocumentsContract.Document.COLUMN_SIZE};
    private void row(MatrixCursor c,String id)throws FileNotFoundException{
        File f=file(id);if(!f.exists())throw new FileNotFoundException();int flags=f.isDirectory()?DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE:DocumentsContract.Document.FLAG_SUPPORTS_WRITE|DocumentsContract.Document.FLAG_SUPPORTS_MOVE;
        if(id.endsWith("readonly.bin"))flags=0;
        if(id.endsWith("verified.bin")||id.endsWith("deletefail.bin"))flags=DocumentsContract.Document.FLAG_SUPPORTS_WRITE|DocumentsContract.Document.FLAG_SUPPORTS_DELETE;
        Object[] values=new Object[c.getColumnCount()];for(int i=0;i<values.length;i++){
            String name=c.getColumnNames()[i];values[i]=name.equals(COL[0])?id:name.equals(COL[1])?f.getName():name.equals(COL[2])?(f.isDirectory()?DocumentsContract.Document.MIME_TYPE_DIR:"application/octet-stream"):name.equals(COL[3])?flags:name.equals(COL[4])?f.length():null;
        }c.addRow(values);
    }
    @Override public Cursor queryDocument(String id,String[] projection)throws FileNotFoundException{MatrixCursor c=new MatrixCursor(projection==null?COL:projection);row(c,id);return c;}
    @Override public Cursor queryChildDocuments(String parent,String[] projection,String sort)throws FileNotFoundException{MatrixCursor c=new MatrixCursor(projection==null?COL:projection);File[] children=file(parent).listFiles();if(children==null)throw new FileNotFoundException();for(File child:children)row(c,"root".equals(parent)?child.getName():parent+"/"+child.getName());return c;}
    @Override public boolean isChildDocument(String parent,String child){return "root".equals(parent)||child.startsWith(parent+"/");}
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal)throws FileNotFoundException{
        File f=file(id);
        if(id.contains("/fail/")&&!"r".equals(mode))throw new FileNotFoundException("Injected write rejection");
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.parseMode(mode));
    }
    @Override public String createDocument(String parent,String mime,String display)throws FileNotFoundException{
        if(parent.endsWith("/same"))return parent.substring(0,parent.length()-4)+"src/copy.bin";
        if(display.contains("/")||display.contains("\\"))throw new FileNotFoundException();
        String id=parent+"/"+UUID.randomUUID()+".bin";try{if(!file(id).createNewFile())throw new IOException();return id;}catch(IOException failure){throw new FileNotFoundException();}
    }
    @Override public String moveDocument(String id,String from,String to)throws FileNotFoundException{
        if(id.endsWith("readonly.bin")||!id.substring(0,id.lastIndexOf('/')).equals(from))throw new FileNotFoundException("Not movable");
        String next=to+"/"+id.substring(id.lastIndexOf('/')+1);
        if(file(next).exists()||!file(id).renameTo(file(next)))throw new FileNotFoundException("Move failed");return next;
    }
    @Override public void deleteDocument(String id)throws FileNotFoundException{if(!id.endsWith("/verified.bin")||!file(id).delete())throw new FileNotFoundException("Synthetic delete rejected");}
    @Override public Bundle call(String method,String arg,Bundle extras){
        if(!"a.setup".equals(method)&&!"a.cleanup".equals(method)&&!"a.inspect".equals(method))return super.call(method,arg,extras);
        if(android.os.Binder.getCallingUid()!=android.os.Process.myUid())throw new SecurityException("Fixture owner only");
        if(arg==null||!arg.matches("a[0-9a-f]{32}"))throw new IllegalArgumentException("Run required");
        try{
            File base=file(arg);Bundle result=new Bundle();
            if(method.equals("a.setup")){
                if(base.exists())throw new IOException("Unique run exists");
                for(String name:new String[]{"src","dst","fail","same","detached"})if(!file(arg+"/"+name).mkdirs())throw new IOException();
                for(String name:new String[]{"copy.bin","move.bin","readonly.bin","cancel.bin","verified.bin","deletefail.bin"})try(FileOutputStream out=new FileOutputStream(file(arg+"/src/"+name))){out.write(DATA);}
                try(FileOutputStream out=new FileOutputStream(file(arg+"/detached/verified.bin"))){out.write(DATA);}
                result.putInt("fixtureUid",android.os.Process.myUid());
                getContext().getContentResolver().notifyChange(DocumentsContract.buildRootsUri(AUTHORITY),null);
            }else if("a.inspect".equals(method)){
                result.putBoolean("copySourceExists",file(arg+"/src/copy.bin").isFile());
                result.putBoolean("moveSourceExists",file(arg+"/src/move.bin").isFile());
                result.putBoolean("verifiedSourceExists",file(arg+"/src/verified.bin").isFile());
                result.putBoolean("readonlySourceExists",file(arg+"/src/readonly.bin").isFile());
                result.putBoolean("detachedSourceExists",file(arg+"/detached/verified.bin").isFile());
                File[] targets=file(arg+"/dst").listFiles();int count=targets==null?0:targets.length;
                result.putInt("targetCount",count);
                result.putString("targetDiagnostics",describeTargets(targets));
                boolean bytesMatch=false;
                if(count==1){
                    try(InputStream input=new FileInputStream(targets[0])){
                        byte[] bytes=new byte[DATA.length+1];
                        int read=input.read(bytes);
                        result.putInt("targetFirstRead",read);
                        bytesMatch=read==DATA.length&&input.read()==-1&&Arrays.equals(DATA,Arrays.copyOf(bytes,read));
                    }catch(IOException failure){
                        bytesMatch=false;
                        result.putString("targetReadError",failure.getClass().getSimpleName());
                    }
                }
                result.putBoolean("targetBytesMatch",bytesMatch);
            }else {erase(base);getContext().getContentResolver().notifyChange(DocumentsContract.buildRootsUri(AUTHORITY),null);}
            return result;
        }catch(IOException e){throw new IllegalStateException("Fixture setup failed",e);}
    }

    private static String describeTargets(File[] targets){
        StringBuilder detail=new StringBuilder("expected bytes=").append(DATA.length)
                .append(" sha256=").append(hex(sha256().digest(DATA)));
        if(targets==null)return detail.append("\ntarget listing unavailable").toString();
        Arrays.sort(targets,Comparator.comparing(File::getName));
        for(int index=0;index<Math.min(targets.length,16);index++){
            File entry=targets[index];
            detail.append("\n").append(entry.getName());
            if(!entry.isFile()){
                detail.append(entry.isDirectory()?" directory":" other");
                continue;
            }
            detail.append(" bytes=").append(entry.length()).append(" sha256=");
            try(InputStream input=new FileInputStream(entry)){
                MessageDigest digest=sha256();
                byte[] buffer=new byte[4096];
                long bytesRead=0;
                int length;
                while(bytesRead<=65536&&(length=input.read(buffer))!=-1){
                    digest.update(buffer,0,length);
                    bytesRead+=length;
                }
                detail.append(bytesRead<=65536?hex(digest.digest()):"omitted (over 64 KiB)");
            }catch(IOException failure){
                detail.append("unreadable (").append(failure.getClass().getSimpleName()).append(')');
            }
        }
        if(targets.length>16)detail.append("\n").append(targets.length-16).append(" more entries");
        return detail.toString();
    }

    private static MessageDigest sha256(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException failure){throw new AssertionError(failure);}
    }

    private static String hex(byte[] bytes){
        StringBuilder text=new StringBuilder(bytes.length*2);
        for(byte value:bytes)text.append(String.format(Locale.ROOT,"%02x",value&0xff));
        return text.toString();
    }

    private static void erase(File f)throws IOException{File[] children=f.listFiles();if(children!=null)for(File child:children)erase(child);if(f.exists()&&!f.delete())throw new IOException();}
}
