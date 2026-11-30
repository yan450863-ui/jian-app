package cn.jianapp;

import java.io.*;
import java.security.MessageDigest;
import java.util.Arrays;

/** Verified copy only. Source deletion is deliberately not part of this API. */
public final class IncomingTransfer {
    private IncomingTransfer() {}
    public enum Outcome { COPIED, CANCELLED, FAILED, SAME_FILE, MOVED, SOURCE_RETAINED, MOVE_UNCONFIRMED }
    public static final class Result {
        public final Outcome outcome;
        public final boolean verifiedCopy;
        Result(Outcome outcome, boolean verifiedCopy) { this.outcome=outcome;this.verifiedCopy=verifiedCopy; }
    }
    public static final class Control {
        private boolean cancelled, committing;
        /** False means an official move is already committing; do not claim cancellation. */
        public synchronized boolean cancel() { if(committing)return false;cancelled=true;return true; }
        public synchronized boolean isCancelled() { return cancelled; }
        synchronized boolean beginCommit() { if(cancelled)return false;committing=true;return true; }
    }
    public interface Files {
        /** Check URI/document identity and actual open-file identity before any write. */
        boolean sameFile() throws Exception;
        InputStream source() throws Exception;
        /** -1 when the provider cannot report length; a known length must match the copied stream. */
        default long expectedSourceLength() throws Exception { return -1; }
        /** Must not truncate or overwrite an existing nonempty destination. */
        OutputStream freshTarget() throws Exception;
        InputStream target() throws Exception;
    }
    public interface Progress { void update(String phase,long bytes); }
    public interface MoveFiles extends Files {
        /** Recheck granted source identity/metadata immediately before deletion, never resolve by name alone. */
        void validateSource() throws Exception;
        void deleteSource() throws Exception;
        boolean sourceAbsent() throws Exception;
    }
    public static Result move(MoveFiles files,Control control,Progress progress) {
        Result copied=run(files,control,progress);
        if(copied.outcome!=Outcome.COPIED)return copied;
        try {
            files.validateSource();
            Digest source,target;
            try(InputStream in=files.source()){source=consume(in,null,control,progress,"verify");}
            try(InputStream in=files.target()){target=consume(in,null,control,progress,"verify");}
            if(!source.equalsDigest(target))return new Result(Outcome.SOURCE_RETAINED,true);
            files.validateSource();
            if(!control.beginCommit())return new Result(Outcome.SOURCE_RETAINED,true);
        }catch(Exception changed){return new Result(Outcome.SOURCE_RETAINED,true);}
        // Once submitted, an exception does not prove that the provider kept the source.
        try{files.deleteSource();return new Result(files.sourceAbsent()?Outcome.MOVED:Outcome.SOURCE_RETAINED,true);}
        catch(Exception uncertain){return new Result(Outcome.MOVE_UNCONFIRMED,true);}
    }
    public static Result run(Files files, Control control, Progress progress) {
        boolean verified=false;
        try {
            check(control);
            if(files.sameFile())return new Result(Outcome.SAME_FILE,false);
            Digest copied;
            try(InputStream input=files.source();OutputStream output=files.freshTarget()) {
                if(input==null||output==null)throw new IOException("Missing stream");
                copied=consume(input,output,control,progress,"copy");output.flush();
            } // Both streams, including destination close failures, must finish before validation.
            long expected=files.expectedSourceLength();
            if(expected>=0&&copied.count!=expected)throw new IOException("Source length changed or truncated");
            Digest target;
            try(InputStream input=files.target()){target=consume(input,null,control,progress,"verify");}
            if(!copied.equalsDigest(target))throw new IOException("Target verification failed");
            verified=true;
            check(control);
            return new Result(Outcome.COPIED,true);
        } catch(Exception failure) {
            if(control.isCancelled())return new Result(Outcome.CANCELLED,verified);
            return new Result(Outcome.FAILED,verified);
        }
    }
    private static final class Digest {
        final long count;final byte[] hash;
        Digest(long count,byte[] hash){this.count=count;this.hash=hash;}
        boolean equalsDigest(Digest other){return count==other.count&&Arrays.equals(hash,other.hash);}
    }
    private static Digest consume(InputStream input,OutputStream output,Control control,Progress progress,String phase)throws Exception{
        if(input==null)throw new IOException("Missing input");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[65536];long total=0;int count;
        while(true){check(control);count=input.read(bytes);if(count==-1)break;if(count==0)throw new IOException("No progress");check(control);
            if(output!=null)output.write(bytes,0,count);digest.update(bytes,0,count);total+=count;progress.update(phase,total);}
        check(control);return new Digest(total,digest.digest());
    }
    private static void check(Control control)throws InterruptedIOException{if(control.isCancelled())throw new InterruptedIOException("Cancelled");}
}
