package cn.jianapp;

/** Single official provider operation; there is no copy/delete fallback or automatic retry. */
public final class IncomingNativeMove {
    private IncomingNativeMove() {}
    public enum Outcome { MOVED, CANCELLED, UNAVAILABLE, UNCONFIRMED }
    public interface Operation {
        void validate() throws Exception;
        void moveOnce() throws Exception;
        boolean verifyResult() throws Exception;
    }
    public static Outcome run(Operation operation,IncomingTransfer.Control control){
        boolean invoked=false;
        try{
            if(control.isCancelled())return Outcome.CANCELLED;
            operation.validate();
            if(!control.beginCommit())return Outcome.CANCELLED;
            invoked=true;operation.moveOnce();
            return operation.verifyResult()?Outcome.MOVED:Outcome.UNCONFIRMED;
        }catch(Exception failure){return invoked?Outcome.UNCONFIRMED:control.isCancelled()?Outcome.CANCELLED:Outcome.UNAVAILABLE;}
    }
}
