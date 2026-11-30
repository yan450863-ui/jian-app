package cn.jianapp;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pure policy: no shell strings, user paths, remote protocols or encoders. */
final class VideoConvertPolicy {
    static final long MAX_INPUT = 512L * 1024 * 1024;
    static final long RESERVE = 64L * 1024 * 1024;
    static final long MAX_OUTPUTS = 1024L * 1024 * 1024;
    static boolean validId(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                && UUID.fromString(id).toString().equals(id);
    }
    static void checkInput(String id, String input, String authority) {
        if (!validId(id)) throw new IllegalArgumentException();
        URI uri = URI.create(input);
        if (!"content".equals(uri.getScheme()) || !authority.equals(uri.getRawAuthority())
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !("/" + id).equals(uri.getRawPath())) throw new IllegalArgumentException();
    }
    static String format(Map<String,String> params) {
        for (String key : params.keySet())
            if (!Set.of("outputFormat", "audioOnly").contains(key)) throw new IllegalArgumentException();
        String f = params.getOrDefault("outputFormat", "mp4");
        if (!Set.of("mp4", "webm", "mkv", "mp3").contains(f)) throw new IllegalArgumentException();
        String audio = params.getOrDefault("audioOnly", "false");
        if (!"true".equals(audio) && !"false".equals(audio)) throw new IllegalArgumentException();
        return f;
    }
    static boolean audioOnly(String format, Map<String,String> params) {
        return format.equals("mp3") || "true".equals(params.get("audioOnly"));
    }
    static String mime(String format, boolean audio) {
        switch (format) {
            case "mp4": return audio ? "audio/mp4" : "video/mp4";
            case "webm": return audio ? "audio/webm" : "video/webm";
            case "mkv": return audio ? "audio/x-matroska" : "video/x-matroska";
            default: return "audio/mpeg";
        }
    }
    static boolean compatible(String format, String video, String audio, boolean onlyAudio) {
        if (onlyAudio && audio == null || !onlyAudio && video == null) return false;
        Set<String> videos, audios;
        switch (format) {
            case "mp4": videos = Set.of("h264", "hevc", "mpeg4", "av1"); audios = Set.of("aac", "alac"); break;
            case "webm": videos = Set.of("vp8", "vp9", "av1"); audios = Set.of("vorbis", "opus"); break;
            case "mkv": videos = Set.of("h264", "hevc", "mpeg4", "mpeg2video", "vp8", "vp9", "av1", "theora");
                audios = Set.of("aac", "mp3", "alac", "flac", "vorbis", "opus", "ac3", "eac3", "pcm_s16le", "pcm_s24le"); break;
            case "mp3": return onlyAudio && "mp3".equals(audio);
            default: return false;
        }
        return (onlyAudio || videos.contains(video)) && (audio == null || audios.contains(audio));
    }
    /** Force a known self-contained demuxer; never autodetect playlist/concat/image inputs. */
    static String demuxer(byte[] bytes, int count) {
        if (count < 12) throw new IllegalArgumentException();
        String prefix = new String(bytes, 0, Math.min(count, 256), StandardCharsets.ISO_8859_1);
        if (prefix.contains("#EXTM3U")) throw new UnsupportedOperationException("PLAYLIST");
        if (prefix.substring(4,8).equals("ftyp") || prefix.substring(4,8).equals("moov")
                || prefix.substring(4,8).equals("mdat") || prefix.substring(4,8).equals("wide")) return "mov";
        if ((bytes[0]&255)==0x1a && (bytes[1]&255)==0x45 && (bytes[2]&255)==0xdf && (bytes[3]&255)==0xa3) return "matroska";
        if (prefix.startsWith("ID3") || (bytes[0]&255)==255 && (bytes[1]&0xe0)==0xe0 && (bytes[1]&6)!=0) return "mp3";
        if ((bytes[0]&255)==255 && (bytes[1]&0xf6)==0xf0) return "aac";
        if (prefix.startsWith("fLaC")) return "flac";
        if (prefix.startsWith("OggS")) return "ogg";
        if (prefix.startsWith("RIFF") && prefix.substring(8,12).equals("WAVE")) return "wav";
        if (count > 376 && bytes[0]==0x47 && bytes[188]==0x47 && bytes[376]==0x47) return "mpegts";
        throw new IllegalArgumentException();
    }
    static String muxer(String f) { return f.equals("mkv") ? "matroska" : f; }
    static String outputDemuxer(String f) {
        return f.equals("mp4") ? "mov" : f.equals("webm") || f.equals("mkv") ? "matroska" : "mp3";
    }
    static String[] arguments(String inputFd, String outputFd, String demuxer, String format,
                              boolean audioOnly, int videoIndex, int audioIndex) {
        ArrayList<String> args = new ArrayList<>(List.of("-hide_banner", "-loglevel", "warning", "-nostdin",
                "-xerror", "-y", "-protocol_whitelist", "file", "-format_whitelist", demuxer,
                "-f", demuxer));
        if (demuxer.equals("mov")) args.addAll(List.of("-enable_drefs", "0", "-use_absolute_path", "0"));
        args.addAll(List.of("-i", inputFd));
        if (!audioOnly) args.addAll(List.of("-map", "0:" + videoIndex));
        if (audioIndex >= 0) args.addAll(List.of("-map", "0:" + audioIndex));
        args.addAll(List.of("-sn", "-dn", "-map_metadata", "-1", "-map_chapters", "-1", "-c", "copy",
                "-avoid_negative_ts", "make_zero", "-f", muxer(format), outputFd));
        return args.toArray(new String[0]);
    }
}
