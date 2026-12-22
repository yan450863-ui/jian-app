// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Checks duration and sample continuity regardless of which muxer produced the MP4. */
final class HlsOutput {
    private HlsOutput() {}
    static void validate(File output,double expected,AtomicBoolean cancel)throws IOException{
        if(!output.isFile()||output.length()<128)throw new IOException("没有生成有效的 MP4。");
        MediaExtractor reader=new MediaExtractor();
        try {
            reader.setDataSource(output.getAbsolutePath());
            boolean video=false;long duration=0;int videoTrack=-1;
            for(int i=0;i<reader.getTrackCount();i++){
                MediaFormat f=reader.getTrackFormat(i);
                String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("video/")){
                    video=true;
                    videoTrack=i;
                    if(f.containsKey(MediaFormat.KEY_DURATION))duration=Math.max(duration,f.getLong(MediaFormat.KEY_DURATION));
                }
            }
            if(!video)throw new IOException("清单中没有可识别的视频轨道，请选择包含视频的清单。");
            double seconds=duration/1000000.0;
            if(duration<=0||Math.abs(seconds-expected)>Math.max(0.75,Math.min(2.0,expected*0.002)))
                throw new IOException("输出时长与清单不一致，可能有片段损坏或时间戳异常；未保存不完整视频。");
            // HLS can silently skip an unreadable middle segment while retaining the
            // full timeline. Check packet coverage, not just the container duration.
            reader.selectTrack(videoTrack);
            long previous=-1,maxGap=0;long[] cadence=new long[256];int count=0,samples=0;
            while(reader.getSampleTime()>=0){
                LocalHls.check(cancel);
                long time=reader.getSampleTime();
                if(previous>=0&&time>previous){
                    long delta=time-previous;maxGap=Math.max(maxGap,delta);
                    if(count<cadence.length)cadence[count++]=delta;
                }
                previous=time;samples++;if(!reader.advance())break;
            }
            if(samples==0)throw new IOException("输出视频没有有效画面。");
            if(count>0){
                java.util.Arrays.sort(cadence,0,count);
                if(maxGap>Math.max(750000L,cadence[count/2]*12))
                    throw new IOException("视频中存在明显的画面时间缺口，可能有片段损坏。未保存不完整视频。");
            }
        } finally {reader.release();}
    }
}
