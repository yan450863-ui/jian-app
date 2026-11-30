package com.simpleplayer.app;

import java.net.URI;
import java.util.Locale;

/** Android-free input checks shared by the entry and the playback page. */
public final class PlayerInputRules {
    private PlayerInputRules() {}
    public static int position(String value) {
        if (value == null) return 0;
        if (!value.matches("[0-9]{1,18}")) throw new IllegalArgumentException("起始位置必须是非负毫秒整数。");
        long parsed = Long.parseLong(value);
        if (parsed > Integer.MAX_VALUE) throw new IllegalArgumentException("起始位置超出当前播放器支持范围。");
        return (int) parsed;
    }
    public static void uri(String value, boolean legacyFile) {
        if (value == null || value.length() > 16384 || value.chars().anyMatch(c -> c < 32 || c == 127))
            throw new IllegalArgumentException("媒体地址无效。");
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (uri.getRawUserInfo() != null) throw new IllegalArgumentException();
            if (scheme.equals("http") || scheme.equals("https")) {
                if (uri.getHost() == null || uri.getHost().isEmpty() || uri.getPort() > 65535) throw new IllegalArgumentException();
            } else if (scheme.equals("content")) {
                if (uri.getRawAuthority() == null || uri.getRawAuthority().isEmpty() || uri.getFragment() != null) throw new IllegalArgumentException();
            } else if (!(legacyFile && scheme.equals("file") && uri.getPath() != null && uri.getPath().startsWith("/"))) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("请选择有效的媒体文件或 HTTP/HTTPS 地址。"); }
    }
    public static String mime(String value) {
        if (value == null || value.trim().isEmpty() || value.equals("*/*") || value.equals("application/octet-stream")) return null;
        String type = value.trim().toLowerCase(Locale.ROOT);
        if (type.equals("application/x-mpegurl") || type.equals("audio/mpegurl") || type.equals("audio/x-mpegurl")) return "application/x-mpegURL";
        if (type.equals("application/vnd.apple.mpegurl")) return "application/x-mpegURL";
        if (!type.matches("[a-z0-9.+-]+/[a-z0-9.+*-]+")) throw new IllegalArgumentException("媒体类型无效。");
        if (type.equals("audio/*") || type.equals("video/*")) return null;
        if (type.startsWith("audio/") || type.startsWith("video/") || type.equals("application/ogg")
                || type.equals("application/mp4") || type.equals("application/x-matroska")) return type;
        throw new IllegalArgumentException("当前播放器不支持此媒体类型。");
    }
}
