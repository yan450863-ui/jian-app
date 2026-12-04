package cn.jianapp.downloader;

import android.content.Context;
import cn.jianapp.contract.*;
import java.util.*;

/** Register only behind A's signature/user-authorization gate. Does not trust exported share extras. */
public final class DownloadCapabilityHandler implements CapabilityHandler {
    private final Downloads downloads;
    private final boolean background;
    public DownloadCapabilityHandler(Context context){this(context,false);}
    public DownloadCapabilityHandler(Context context, boolean background){downloads=Downloads.get(context);this.background=background;}
    @Override public TaskUpdate start(String taskId,Request request){
        boolean publicOnly=Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(request.capabilityId);
        if(!publicOnly&&!Protocol.DOWNLOAD_HTTP.equals(request.capabilityId))return TaskUpdate.failed(ErrorCode.INVALID_INPUT,"下载能力无效。");
        Set<String> allowed=publicOnly?Set.of("fileName"):Set.of("fileName","userAgent","referer","cookie");
        for(String key:request.parameters.keySet())if(!allowed.contains(key))return TaskUpdate.failed(ErrorCode.INVALID_INPUT,"下载参数不受支持。");
        Map<String,String> headers=new LinkedHashMap<>();
        put(headers,"User-Agent",request.parameters.get("userAgent"));put(headers,"Referer",request.parameters.get("referer"));put(headers,"Cookie",request.parameters.get("cookie"));
        String name=request.parameters.get("fileName");
        if(name!=null&&(name.contains("/")||name.contains("\\")||name.equals(".")||name.equals("..")))return TaskUpdate.failed(ErrorCode.INVALID_INPUT,"文件名不能是路径。");
        try{
            boolean hls="application/vnd.apple.mpegurl".equalsIgnoreCase(request.mimeType)||"application/x-mpegurl".equalsIgnoreCase(request.mimeType);
            String id=downloads.enqueueAuthorized(taskId,request.input,name,headers,hls,publicOnly,background);return update(downloads.get(id));
        }catch(IllegalArgumentException e){return TaskUpdate.failed(ErrorCode.INVALID_INPUT,"下载地址、授权信息或存储状态无效。");}
    }
    @Override public TaskUpdate status(TaskSnapshot previous){return update(resolve(previous));}
    @Override public TaskUpdate cancel(TaskSnapshot previous){DownloadTask task=resolve(previous);
        try{if(task!=null)downloads.cancel(task.id);}catch(IllegalStateException e){return TaskUpdate.failed(ErrorCode.TASK_FAILED,"下载已停止，但停止记录保存失败，请打开下载器处理。");}
        return update(task==null?null:downloads.get(task.id));}
    private DownloadTask resolve(TaskSnapshot p){return p.backendTaskId==null?downloads.findExternal(p.taskId):downloads.get(p.backendTaskId);}
    private static void put(Map<String,String> map,String key,String value){if(value!=null&&!value.isEmpty())map.put(key,value);}
    private TaskUpdate update(DownloadTask t){
        return snapshot(downloads,t==null?null:t.id);
    }
    /** Shared mapping for polling and push; captures result metadata under one queue lock. */
    public static TaskUpdate snapshot(Downloads downloads,String backendTaskId){
        synchronized(downloads){return mapSnapshot(downloads,downloads.get(backendTaskId));}
    }
    public static TaskUpdate durableBackgroundResult(Context context, String taskId) {
        return Downloads.get(context).durableBackgroundResult(taskId);
    }
    private static TaskUpdate mapSnapshot(Downloads downloads,DownloadTask t){
        if(t==null)return TaskUpdate.failed(ErrorCode.TASK_NOT_FOUND,"下载记录不存在。");
        int progress=t.total>0?(int)Math.min(100,t.done*100.0/t.total):-1;
        TaskState state;switch(t.state){
            case QUEUED:state=t.background?(t.everStarted?TaskState.PAUSED:TaskState.ACCEPTED):TaskState.RUNNING;break;
            case PAUSED:state=TaskState.PAUSED;break;
            case COMPLETED:state=TaskState.COMPLETED;break;
            case CANCELLED:state=t.background&&t.cancelPending?TaskState.RUNNING:TaskState.CANCELLED;break;
            case FAILED:state=TaskState.FAILED;break;
            default:state=TaskState.RUNNING;
        }
        Map<String,String> result=new LinkedHashMap<>();String message=t.error;
        if(t.background&&state==TaskState.ACCEPTED&&message.isEmpty())message="等待系统安排下载。";
        if(state==TaskState.COMPLETED){
            if(t.hls&&!downloads.hasConverted(t.id))return new TaskUpdate(TaskState.PAUSED,100,ErrorCode.OK,
                    "完整视频片段已保存，请在下载器中转为 MP4 后获取可播放结果。",t.id,null);
            try{downloads.resultSize(t.id);}catch(java.io.IOException e){return TaskUpdate.failed(ErrorCode.TASK_FAILED,"下载结果已不可用。");}
            result.put("fileName",downloads.resultName(t.id));result.put("mimeType",downloads.resultMime(t.id));
            result.put("uri",downloads.resultUri(t.id).toString());
        }
        return new TaskUpdate(state,state==TaskState.COMPLETED?100:progress,state==TaskState.FAILED?ErrorCode.TASK_FAILED:ErrorCode.OK,message,t.id,result);
    }
}
