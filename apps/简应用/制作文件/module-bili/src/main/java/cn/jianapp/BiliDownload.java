package cn.jianapp;

import com.arthenica.ffmpegkit.*;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class BiliDownload {
    static File run(BiliClient client,BiliClient.Video video,BiliClient.Part part,int quality,File dir,BiliClient.Progress progress)throws Exception{
        progress.update("正在刷新视频地址…",0);BiliClient.Format format=null;
        for(BiliClient.Format f:client.formats(video,part,quality))if(f.quality==quality){format=f;break;}
        if(format==null)throw new IOException("选中的画质已不可用，请重新解析。登录状态或视频权限可能已变化。");
        if(!Double.isFinite(format.seconds)||format.seconds<=0)throw new IOException("未取得有效视频时长，请重新解析。");
        if(format.estimate> BiliClient.MAX_BYTES||format.estimate>0&&dir.getUsableSpace()<format.estimate*2.2+64L*1024*1024)throw new IOException("手机空间不足，或视频超过第一版 8 GB 的处理范围。");
        File v=new File(dir,"video.bin"),a=new File(dir,"audio.bin"),output=new File(dir,"output.mp4");
        long size=client.download(format.video,v,progress,2,format.audio.isEmpty()?75:60,"正在下载视频");
        if(!format.audio.isEmpty())size+=client.download(format.audio,a,progress,60,78,"正在下载音频");
        if(size>BiliClient.MAX_BYTES)throw new IOException("音视频总大小超过 8 GB，第一版暂不处理。");
        client.check();if(dir.getUsableSpace()<size+64L*1024*1024)throw new IOException("合并 MP4 的手机空间不足。");
        merge(v,a.isFile()?a:null,output,format.seconds,client,progress);
        HlsConverter.validate(output,format.seconds,client.cancelled);
        if(a.isFile()){
            MediaExtractor reader=new MediaExtractor();try{reader.setDataSource(output.getAbsolutePath());boolean audio=false;for(int i=0;i<reader.getTrackCount();i++)if(reader.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("audio/"))audio=true;if(!audio)throw new IOException("输出缺少音轨，未保存不完整的视频。");}finally{reader.release();}
        }
        progress.update("MP4 已生成，正在保存…",93);return output;
    }
    static void merge(File video,File audio,File output,double seconds,BiliClient client,BiliClient.Progress progress)throws Exception{
        progress.update("正在合并 MP4…",79);client.check();
        List<String> args=new ArrayList<>(Arrays.asList("-hide_banner","-loglevel","error","-nostdin","-xerror","-y","-protocol_whitelist","file","-i",video.getAbsolutePath()));
        if(audio!=null)args.addAll(Arrays.asList("-i",audio.getAbsolutePath()));
        args.addAll(Arrays.asList("-map","0:v:0","-map",audio==null?"0:a:0?":"1:a:0","-sn","-dn","-c","copy","-movflags","+faststart",output.getAbsolutePath()));
        CountDownLatch done=new CountDownLatch(1);
        FFmpegKitConfig.setSessionHistorySize(2);
        FFmpegSession session=FFmpegKit.executeWithArgumentsAsync(args.toArray(new String[0]),s->done.countDown(),log->{},statistics->{
            progress.update("正在合并 MP4…",79+(int)Math.max(0,Math.min(13,seconds>0?statistics.getTime()*13/(seconds*1000):0)));
        });
        while(!done.await(200,TimeUnit.MILLISECONDS))if(client.cancelled.get())FFmpegKit.cancel(session.getSessionId());
        client.check();if(!ReturnCode.isSuccess(session.getReturnCode()))throw new IOException("无法合并 MP4，视频可能损坏或编码不兼容。");
    }
    static void copy(File input,OutputStream out,BiliClient client,BiliClient.Progress progress)throws Exception{
        try(InputStream in=new FileInputStream(input)){byte[] b=new byte[65536];long total=0,last=0;int n;while((n=in.read(b))!=-1){client.check();out.write(b,0,n);total+=n;long now=System.currentTimeMillis();if(now-last>300){last=now;progress.update("正在保存 MP4…",93+(int)(total*6/input.length()));}}out.flush();}
    }
}
