package cn.jianapp;

import android.os.ParcelFileDescriptor;
import com.arthenica.ffmpegkit.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Bounded adapter around the existing signed FFmpeg engine, never an alternative engine. */
final class VideoConvertEngine {
    interface Progress { void update(int percent); }
    static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        final String safe;
        Failure(String safe) { this.safe = safe; }
    }
    static final class Control {
        final AtomicBoolean cancel = new AtomicBoolean();
        volatile String stopReason;
        void check() {
            if (cancel.get() || Thread.currentThread().isInterrupted()) throw new CancellationException();
        }
    }
    private static final class Media {
        String video, audio;
        int videoIndex = -1, audioIndex = -1;
        long videoPackets, audioPackets;
        double seconds;
        double videoSeconds, audioSeconds;
    }

    static void convert(File input, File partial, String format, boolean audioOnly,
                        Control control, Progress progress) throws Exception {
        byte[] prefix = new byte[4096]; int count;
        try (InputStream stream = new FileInputStream(input)) { count = stream.read(prefix); }
        String demuxer;
        try { demuxer = VideoConvertPolicy.demuxer(prefix, count); }
        catch (UnsupportedOperationException e) {
            throw new Failure("UNSUPPORTED：单个 M3U8 文件不含视频片段，请使用本地文件夹 M3U8 合并入口。");
        } catch (IllegalArgumentException e) { throw new Failure("UNSUPPORTED：不是受支持的独立媒体文件。"); }
        control.check();
        // Native exceptional logging can print arguments. Only anonymous descriptor paths are passed.
        try (ParcelFileDescriptor in = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)) {
            String inputFd = "/proc/self/fd/" + in.getFd();
            Media source = probe(inputFd, demuxer, control, input.getParentFile());
            if (!VideoConvertPolicy.compatible(format, source.video, source.audio, audioOnly))
                throw new Failure("UNSUPPORTED：当前编码不能直接封装为所选格式，现有引擎接入不进行重新编码。");
            if (input.getUsableSpace() < input.length() * 2 + VideoConvertPolicy.RESERVE)
                throw new Failure("可用空间不足，请清理空间后重试。");
            progress.update(25);
            try (ParcelFileDescriptor out = ParcelFileDescriptor.open(partial,
                    ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_READ_WRITE)) {
                CountDownLatch done = new CountDownLatch(1);
                AtomicBoolean warnings = new AtomicBoolean();
                FFmpegSession session = FFmpegSession.create(VideoConvertPolicy.arguments(inputFd,
                        "/proc/self/fd/" + out.getFd(), demuxer, format, audioOnly, source.videoIndex, source.audioIndex),
                        s -> done.countDown(), log -> {
                            if (log.getLevel().getValue() >= 0 && log.getLevel().getValue() <= Level.AV_LOG_WARNING.getValue())
                                warnings.set(true);
                        }, stats -> {
                            if (source.seconds > 0) progress.update(25 + (int)Math.min(60,
                                    Math.max(0, stats.getTime() * 60.0 / (source.seconds * 1000))));
                        }, LogRedirectionStrategy.NEVER_PRINT_LOGS);
                FFmpegKitConfig.asyncFFmpegExecute(session);
                await(session, done, control, partial.getParentFile(), partial);
                if (!ReturnCode.isSuccess(session.getReturnCode()) || warnings.get())
                    throw new Failure("无法完整转换：媒体损坏、时间戳异常或目标容器不支持此编码，未发布输出。");
                android.system.Os.fsync(out.getFileDescriptor());
            }
            control.check();
            if (!partial.isFile() || partial.length() < 128) throw new Failure("未生成有效媒体文件。");
            progress.update(88);
            try (ParcelFileDescriptor result = ParcelFileDescriptor.open(partial, ParcelFileDescriptor.MODE_READ_ONLY)) {
                Media output = probe("/proc/self/fd/" + result.getFd(), VideoConvertPolicy.outputDemuxer(format), control, partial.getParentFile());
                boolean sameVideo = audioOnly ? output.video == null
                        : Objects.equals(source.video, output.video) && source.videoPackets > 0 && source.videoPackets == output.videoPackets;
                boolean sameAudio = Objects.equals(source.audio, output.audio)
                        && (source.audio == null || source.audioPackets > 0 && source.audioPackets == output.audioPackets);
                double expected = audioOnly && source.audioSeconds > 0 ? source.audioSeconds
                        : !audioOnly && source.videoSeconds > 0 ? Math.max(source.videoSeconds, source.audioSeconds) : source.seconds;
                if (!sameVideo || !sameAudio || output.seconds <= 0
                        || expected > 0 && Math.abs(expected - output.seconds) > Math.max(1.0, expected * .01))
                    throw new Failure("输出轨道、数据包或时长校验失败，未发布不完整文件。");
            }
        }
    }

    private static Media probe(String fd, String demuxer, Control control, File directory) throws Exception {
        ArrayList<String> args = new ArrayList<>(List.of("-v", "error", "-protocol_whitelist", "file",
                "-format_whitelist", demuxer, "-f", demuxer));
        if (demuxer.equals("mov")) args.addAll(List.of("-enable_drefs", "0", "-use_absolute_path", "0"));
        args.addAll(List.of("-count_packets", "-show_entries",
                "stream=index,codec_type,codec_name,duration,nb_read_packets:stream_disposition=attached_pic:format=duration",
                "-of", "json", "-i", fd));
        CountDownLatch done = new CountDownLatch(1);
        StringBuilder json = new StringBuilder(); AtomicBoolean oversized = new AtomicBoolean();
        FFprobeSession session = FFprobeSession.create(args.toArray(new String[0]), s -> done.countDown(), log -> {
            // FFprobe structured stdout only; raw diagnostics never leave the native session.
            if (log.getLevel() == Level.AV_LOG_STDERR) synchronized (json) {
                if (json.length() + log.getMessage().length() > 256 * 1024) oversized.set(true);
                else json.append(log.getMessage());
            }
        }, LogRedirectionStrategy.NEVER_PRINT_LOGS);
        FFmpegKitConfig.asyncFFprobeExecute(session);
        await(session, done, control, directory, null);
        if (!ReturnCode.isSuccess(session.getReturnCode()) || oversized.get()) throw new Failure("无法读取完整媒体信息。");
        JSONObject data;
        synchronized (json) { data = new JSONObject(json.toString()); }
        Media media = new Media();
        JSONObject f = data.optJSONObject("format");
        media.seconds = duration(f == null ? null : f.optString("duration"));
        JSONArray streams = data.optJSONArray("streams");
        if (streams == null || streams.length() > 32) throw new Failure("UNSUPPORTED：媒体轨道信息无效或过多。");
        for (int i = 0; i < streams.length(); i++) {
            JSONObject s = streams.getJSONObject(i);
            String type = s.optString("codec_type"), codec = s.optString("codec_name");
            JSONObject disposition = s.optJSONObject("disposition");
            if ("video".equals(type) && media.video == null && (disposition == null || disposition.optInt("attached_pic") == 0)) {
                media.video = codec; media.videoIndex = s.getInt("index"); media.videoPackets = s.optLong("nb_read_packets", -1);
                media.videoSeconds = duration(s.optString("duration"));
                media.seconds = Math.max(media.seconds, media.videoSeconds);
            }
            if ("audio".equals(type) && media.audio == null) {
                media.audio = codec; media.audioIndex = s.getInt("index"); media.audioPackets = s.optLong("nb_read_packets", -1);
                media.audioSeconds = duration(s.optString("duration"));
                media.seconds = Math.max(media.seconds, media.audioSeconds);
            }
        }
        return media;
    }
    private static double duration(String value) {
        try { double d = Double.parseDouble(value); return Double.isFinite(d) && d > 0 ? d : 0; }
        catch (Exception e) { return 0; }
    }
    private static void await(Session session, CountDownLatch done, Control control, File directory, File output) throws Exception {
        boolean interrupted = false, lowDisk = false, tooLarge = false;
        long started = android.os.SystemClock.elapsedRealtime(); boolean expired = false;
        while (true) {
            try { if (done.await(150, TimeUnit.MILLISECONDS)) break; }
            catch (InterruptedException e) { interrupted = true; control.cancel.set(true); }
            Future<?> future = session.getFuture();
            if (future != null && future.isDone() && !future.isCancelled()) {
                // FFmpegKit's task does not catch LinkageError; its completion callback may be
                // skipped although the native call has unwound. Never wait forever on that path.
                try { future.get(); }
                catch (ExecutionException e) { throw new Failure("视频引擎执行异常，未发布输出。"); }
                catch (InterruptedException e) { interrupted = true; control.cancel.set(true); }
                break;
            }
            lowDisk |= directory.getUsableSpace() < VideoConvertPolicy.RESERVE;
            tooLarge |= output != null && output.length() > VideoConvertPolicy.MAX_INPUT * 2;
            expired |= android.os.SystemClock.elapsedRealtime() - started > 30 * 60 * 1000L;
            if (control.cancel.get() || lowDisk || tooLarge || expired) requestCancel(session);
        }
        // Callback is after native execution; draining logs avoids inspecting incomplete probe JSON.
        session.getAllLogs(1000);
        if (interrupted) Thread.currentThread().interrupt();
        control.check();
        if (lowDisk) throw new Failure("可用空间不足，转换已停止且未发布临时文件。");
        if (tooLarge) throw new Failure("输出超过单任务空间上限，转换已停止。");
        if (expired) throw new Failure("转换超过 30 分钟处理时限，请检查媒体文件后重试。");
    }
    private static void requestCancel(Session session) {
        // Do not let a bridge/linkage error escape while native code can still be reading files.
        try { FFmpegKit.cancel(session.getSessionId()); } catch (RuntimeException | LinkageError ignored) { }
    }
}
