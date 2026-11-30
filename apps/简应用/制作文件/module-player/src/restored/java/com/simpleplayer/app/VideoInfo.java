package com.simpleplayer.app;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import java.io.File;

final class VideoInfo {
    String name = "本地视频", mime = "未知", frameRate = "未知";
    int width, height, rotation;
    long duration, bytes = -1, bitRate;
    boolean metadataAvailable;
    boolean audioOnly;
    android.graphics.Bitmap cover;
    String artist = "", album = "";
    String title = "";

    static VideoInfo read(Context context, Uri uri) {
        VideoInfo result = new VideoInfo();
        if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
            result.name = uri.getLastPathSegment();
            if (result.name == null || result.name.isEmpty()) result.name="网络媒体";
            return result; // Media3 owns network access; do not open a second unbounded metadata connection.
        }
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            File file = new File(uri.getPath());
            result.name = file.getName();
            if (file.exists()) result.bytes = file.length();
        } else {
            try (Cursor cursor = context.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) result.name = cursor.getString(nameIndex);
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) result.bytes = cursor.getLong(sizeIndex);
                }
            } catch (RuntimeException ignored) { /* Some providers expose no metadata columns. */ }
        }
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try {
            reader.setDataSource(context, uri);
            result.width = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            result.height = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            result.rotation = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            result.duration = number(reader, MediaMetadataRetriever.METADATA_KEY_DURATION);
            result.bitRate = number(reader, MediaMetadataRetriever.METADATA_KEY_BITRATE);
            String type = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            if (type != null) result.mime = type;
            String rate = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
            if (rate != null) result.frameRate = rate + " fps";
            result.metadataAvailable = result.width > 0 && result.height > 0;
            result.audioOnly = "yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                    && !"yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO));
            byte[] artwork = reader.getEmbeddedPicture();
            if (artwork != null && artwork.length <= 12 * 1024 * 1024) {
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(artwork,0,artwork.length,options);
                options.inSampleSize = 1;
                while(options.outWidth/options.inSampleSize>600 || options.outHeight/options.inSampleSize>600) options.inSampleSize*=2;
                options.inJustDecodeBounds = false;
                result.cover=android.graphics.BitmapFactory.decodeByteArray(artwork,0,artwork.length,options);
            }
            String artist = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String title = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String album = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            if (artist != null) result.artist = artist;
            if (title != null) result.title = title;
            if (album != null) result.album = album;
        } catch (RuntimeException ignored) { /* Playback may still succeed without metadata. */ }
        finally { try { reader.release(); } catch (Exception ignored) {} }
        return result;
    }
    private static long number(MediaMetadataRetriever reader, int key) {
        try { return Long.parseLong(reader.extractMetadata(key)); }
        catch (RuntimeException ignored) { return 0; }
    }
    String describe(Context context) {
        boolean swapped = rotation == 90 || rotation == 270;
        String size = width > 0 && height > 0 ? width + " × " + height : "未知";
        String displaySize = width > 0 && height > 0
                ? (swapped ? height + " × " + width : size) : "未知";
        return "文件名：" + name
                + (audioOnly ? "\n\n类型：音乐\n艺术家：" + (artist.isEmpty() ? "未知" : artist)
                    + "\n专辑：" + (album.isEmpty() ? "未知" : album)
                    : "\n\n编码尺寸：" + size + "\n显示尺寸：" + displaySize + "\n旋转角度：" + rotation + "°")
                + "\n时长：" + (duration > 0 ? PlaybackRules.time(duration) : "未知")
                + "\n文件大小：" + (bytes >= 0 ? Formatter.formatFileSize(context, bytes) : "未知")
                + "\n媒体类型：" + mime
                + "\n码率：" + (bitRate > 0 ? bitRate / 1000 + " kb/s" : "未知")
                + (audioOnly ? "" : "\n拍摄帧率：" + frameRate);
    }
}

