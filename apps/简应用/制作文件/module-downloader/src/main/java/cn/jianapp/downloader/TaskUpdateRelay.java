package cn.jianapp.downloader;

import cn.jianapp.contract.TaskUpdate;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;

/** Serial asynchronous delivery; callbacks never execute while holding the owner's lock. */
final class TaskUpdateRelay {
    interface Listener { void onTaskUpdate(String externalId, TaskUpdate update); }
    private final Object lock;
    private final Executor executor;
    private final Map<String,TaskUpdate> offered=new HashMap<>();
    private Listener listener;
    private long generation;

    TaskUpdateRelay(Object lock,Executor executor){this.lock=lock;this.executor=executor;}
    void setListener(Listener next){
        synchronized(lock){listener=next;generation++;offered.clear();}
    }
    void publish(String externalId,TaskUpdate update){
        if(externalId==null||externalId.isEmpty()||update==null)return;
        synchronized(lock){
            if(listener==null||same(offered.get(externalId),update))return;
            offered.put(externalId,update);
            Listener recipient=listener;long epoch=generation;
            executor.execute(()->{
                // Wait for enqueue/persist/cancel to release its outer Downloads lock.
                synchronized(lock){if(epoch!=generation||recipient!=listener)return;}
                try{recipient.onTaskUpdate(externalId,update);}
                catch(RuntimeException ignored){
                    // One host failure must not kill delivery of later tasks. Permit retry.
                    synchronized(lock){
                        if(epoch==generation&&offered.get(externalId)==update)offered.remove(externalId);
                    }
                }
            });
        }
    }
    private static boolean same(TaskUpdate a,TaskUpdate b){
        return a!=null&&a.state==b.state&&a.progress==b.progress&&a.errorCode==b.errorCode
                &&Objects.equals(a.message,b.message)&&Objects.equals(a.backendTaskId,b.backendTaskId)
                &&Objects.equals(a.result,b.result);
    }
}
