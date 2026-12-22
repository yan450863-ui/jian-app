package cn.jianapp;

import com.arthenica.ffmpegkit.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class HlsConverter {
    private static final AtomicBoolean RUNNING=new AtomicBoolean();
    static void convert(LocalHls.Source source,LocalHls.Plan plan,File dir,AtomicBoolean cancel,LocalHls.Progress progress)throws Exception{
        if(!RUNNING.compareAndSet(false,true))throw new IOException("已有一个视频正在处理，请稍后重试。");
        try {
            LocalHls.check(cancel);
            if(plan.bytes>0 && dir.getUsableSpace()<plan.bytes*2.15+64*1024*1024)
                throw new IOException("手机可用空间不足。建议至少再预留约 "+String.format(java.util.Locale.CHINA,"%.1f GB",(plan.bytes*2.15+64*1024*1024)/1073741824.0)+"，用于临时片段和 MP4。");
            LocalHls.stage(source,plan,dir,cancel,progress);
            File output=new File(dir,"output.mp4");
            progress.update("正在合并为 MP4…",36);
            FFmpegKitConfig.setSessionHistorySize(2);
            CountDownLatch done=new CountDownLatch(1);
            String[] args={"-hide_banner","-loglevel","warning","-nostdin","-xerror","-y",
                    "-protocol_whitelist","file,crypto","-allowed_extensions","ALL","-f","hls",
                    "-i",new File(dir,"input.m3u8").getAbsolutePath(),"-map","0:v:0","-map","0:a:0?",
                    "-sn","-dn","-c","copy","-avoid_negative_ts","make_zero","-movflags","+faststart",output.getAbsolutePath()};
            FFmpegSession session=FFmpegKit.executeWithArgumentsAsync(args,s->done.countDown(),log->{},statistics->{
                int p=36+(int)Math.max(0,Math.min(49,statistics.getTime()*49/(plan.seconds*1000)));
                progress.update("正在合并为 MP4…",p);
            });
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos((long)Math.max(45,Math.min(3600,plan.seconds)));
            boolean timedOut=false;
            try {
                while(!done.await(200,TimeUnit.MILLISECONDS)) {
                    if(System.nanoTime()-deadline>=0) timedOut=true;
                    if(cancel.get()||timedOut) FFmpegKit.cancel(session.getSessionId());
                }
            } catch(InterruptedException e) {
                FFmpegKit.cancel(session.getSessionId());
                // Do not remove inputs while native code is still reading them.
                while(!done.await(200,TimeUnit.MILLISECONDS)) FFmpegKit.cancel(session.getSessionId());
                throw new CancellationException();
            }
            LocalHls.check(cancel);
            if(timedOut) throw new IOException("合并超时，请稍后重试。");
            if(!ReturnCode.isSuccess(session.getReturnCode())) {
                android.util.Log.w("JianHls",session.getAllLogsAsString());
                throw new IOException("无法完成转换。视频片段可能损坏、密钥不匹配，或编码无法直接放入 MP4。第一版不进行重新编码。");
            }
            for(Log log:session.getAllLogs()) {
                if(log.getLevel().getValue()>=0&&log.getLevel().getValue()<=Level.AV_LOG_WARNING.getValue()) {
                    android.util.Log.w("JianHls",log.getMessage());
                    throw new IOException("视频片段或时间戳存在异常，无法保证完整合并。请检查下载文件后重试。");
                }
            }
            validate(output,plan.seconds,cancel);
            progress.update("MP4 已生成，正在保存…",87);
        } finally {RUNNING.set(false);}
    }
    static void validate(File output,double expected,AtomicBoolean cancel)throws IOException{
        HlsOutput.validate(output,expected,cancel);
    }
    static void clean(File dir){
        // This directory is always a job-owned, flat cache directory, never user input.
        File[] files=dir.listFiles();if(files!=null)for(File f:files)if(f.isFile())f.delete();dir.delete();
    }
}
