import cn.jianapp.IncomingTransfer;
import cn.jianapp.IncomingNativeMove;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Real production copy and native-move orchestrators; Android URI grants are device-only tests. */
public final class IncomingTransferTests {
    private static int passed;
    public static void main(String[] args) {
        test("copy preserves source and verifies closed target",()->{Files f=new Files();eq(IncomingTransfer.Outcome.COPIED,copy(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.closed&&f.targetReads==1&&Arrays.equals(f.data,f.output.toByteArray()));});
        test("write failure is not success",()->{Files f=new Files();f.failWrite=true;eq(IncomingTransfer.Outcome.FAILED,copy(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);});
        test("close failure precedes verification",()->{Files f=new Files();f.failClose=true;eq(IncomingTransfer.Outcome.FAILED,copy(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.targetReads==0);});
        test("target corruption fails SHA",()->{Files f=new Files();f.corrupt=true;eq(IncomingTransfer.Outcome.FAILED,copy(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);});
        test("known source length mismatch rejected",()->{Files f=new Files();f.wrongLength=true;eq(IncomingTransfer.Outcome.FAILED,copy(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);});
        test("same source alias rejected before write",()->{Files f=new Files();f.same=true;eq(IncomingTransfer.Outcome.SAME_FILE,copy(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.opens==0);});
        test("cancel before copy opens nothing",()->{Files f=new Files();IncomingTransfer.Control c=new IncomingTransfer.Control();c.cancel();eq(IncomingTransfer.Outcome.CANCELLED,copy(f,c,(p,n)->{}).outcome);check(f.opens==0);});
        test("cancel during write",()->{Files f=new Files();IncomingTransfer.Control c=new IncomingTransfer.Control();eq(IncomingTransfer.Outcome.CANCELLED,copy(f,c,(p,n)->{if(p.equals("copy"))c.cancel();}).outcome);});
        test("cancel during verify",()->{Files f=new Files();IncomingTransfer.Control c=new IncomingTransfer.Control();eq(IncomingTransfer.Outcome.CANCELLED,copy(f,c,(p,n)->{if(p.equals("verify"))c.cancel();}).outcome);});
        test("native move once then verify",()->{Move m=new Move();eq(IncomingNativeMove.Outcome.MOVED,IncomingNativeMove.run(m,new IncomingTransfer.Control()));check(m.calls==1&&m.verified==1);});
        test("unsupported/read-only/cross-provider preflight calls no move",()->{Move m=new Move();m.invalid=true;eq(IncomingNativeMove.Outcome.UNAVAILABLE,IncomingNativeMove.run(m,new IncomingTransfer.Control()));check(m.calls==0);});
        test("cancel native move before submit",()->{Move m=new Move();IncomingTransfer.Control c=new IncomingTransfer.Control();c.cancel();eq(IncomingNativeMove.Outcome.CANCELLED,IncomingNativeMove.run(m,c));check(m.calls==0);});
        test("move exception uncertain and never retries",()->{Move m=new Move();m.throwMove=true;eq(IncomingNativeMove.Outcome.UNCONFIRMED,IncomingNativeMove.run(m,new IncomingTransfer.Control()));check(m.calls==1);});
        test("bad returned move identity not success",()->{Move m=new Move();m.badResult=true;eq(IncomingNativeMove.Outcome.UNCONFIRMED,IncomingNativeMove.run(m,new IncomingTransfer.Control()));check(m.calls==1);});
        test("cancel after native submit cannot claim cancellation",()->{IncomingTransfer.Control c=new IncomingTransfer.Control();Move m=new Move(){public void moveOnce(){super.moveOnce();check(!c.cancel());}};eq(IncomingNativeMove.Outcome.MOVED,IncomingNativeMove.run(m,c));});
        test("verified move deletes only after complete hash check",()->{Verified f=new Verified();eq(IncomingTransfer.Outcome.MOVED,IncomingTransfer.move(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.deletes==1&&f.targetReads>=2);});
        test("changed source never deleted",()->{Verified f=new Verified();f.changed=true;eq(IncomingTransfer.Outcome.SOURCE_RETAINED,IncomingTransfer.move(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.deletes==0);});
        test("corrupt target never deletes source",()->{Verified f=new Verified();f.corrupt=true;eq(IncomingTransfer.Outcome.FAILED,IncomingTransfer.move(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.deletes==0);});
        test("cancelled copy never deletes source",()->{Verified f=new Verified();IncomingTransfer.Control c=new IncomingTransfer.Control();eq(IncomingTransfer.Outcome.CANCELLED,IncomingTransfer.move(f,c,(p,n)->c.cancel()).outcome);check(f.deletes==0);});
        test("delete exception is uncertain and not retried",()->{Verified f=new Verified();f.deleteFails=true;eq(IncomingTransfer.Outcome.MOVE_UNCONFIRMED,IncomingTransfer.move(f,new IncomingTransfer.Control(),(p,n)->{}).outcome);check(f.deletes==1);});
        System.out.println("PASS: "+passed+" production copy/native/verified-move orchestrator tests");
    }
    private static IncomingTransfer.Result copy(Files f,IncomingTransfer.Control c,IncomingTransfer.Progress p){return IncomingTransfer.run(f,c,p);}
    private static class Move implements IncomingNativeMove.Operation{boolean invalid,throwMove,badResult;int calls,verified;public void validate(){if(invalid)throw new IllegalStateException();}public void moveOnce(){calls++;if(throwMove)throw new IllegalStateException();}public boolean verifyResult(){verified++;return !badResult;}}
    private static class Files implements IncomingTransfer.Files{
        final byte[] data="copied-内容".getBytes(StandardCharsets.UTF_8);final ByteArrayOutputStream output=new ByteArrayOutputStream();
        boolean same,failWrite,failClose,corrupt,wrongLength,closed;int opens,targetReads;
        public boolean sameFile(){return same;}public InputStream source(){return new ByteArrayInputStream(data);}public long expectedSourceLength(){return data.length+(wrongLength?1:0);}
        public OutputStream freshTarget(){opens++;return new OutputStream(){public void write(int b)throws IOException{if(failWrite)throw new IOException();output.write(b);}public void close()throws IOException{closed=true;if(failClose)throw new IOException();}};}
        public InputStream target(){check(closed);targetReads++;return new ByteArrayInputStream(corrupt?new byte[]{1}:output.toByteArray());}
    }
    private static final class Verified extends Files implements IncomingTransfer.MoveFiles{
        boolean changed,deleteFails;int deletes;
        public void validateSource()throws Exception{if(changed)throw new IOException();}
        public void deleteSource()throws Exception{check(closed&&targetReads>=2);deletes++;if(deleteFails)throw new IOException();}
        public boolean sourceAbsent(){return deletes==1;}
    }
    private static void check(boolean b){if(!b)throw new AssertionError();}private static void eq(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
    private static void test(String s,Runnable r){r.run();passed++;System.out.println("PASS "+s);}
}
