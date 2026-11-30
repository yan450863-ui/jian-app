package cn.jianapp.downloader.core;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.URI;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sequential storage backend for Android documents. Only the selected document holds payload bytes. */
public final class DocumentDownload {
    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)", Pattern.CASE_INSENSITIVE);

    public record Metadata(String name, String mime) {}
    public record Result(String mime, long bytes) {}
    public interface Target {
        ParcelFileDescriptor open(Metadata metadata) throws IOException;
        String version();
        void recordVersion(String version) throws IOException;
    }

    private DocumentDownload() {}

    public static ParcelFileDescriptor open(ContentResolver resolver, Uri uri) throws IOException {
        ParcelFileDescriptor descriptor = resolver.openFileDescriptor(uri, "rw");
        if (descriptor == null) throw storage();
        return descriptor;
    }

    public static Result transfer(URI source, Map<String, String> headers, boolean hls, Target target,
                                  DownloadEngine.Control control, DownloadEngine.Progress progress) throws IOException {
        if (hls) throw new DownloadException(DownloadException.Code.INVALID_SOURCE, "HLS requires separate storage");
        // On a first run the GET supplies the name and type before any file is created.
        try (HttpTransport.Response first = HttpTransport.open(source, source, headers, null, null, control)) {
            if (first.status() != 200) throw status(first.status());
            String name = DownloadFileNames.filename(first.header("Content-Disposition"), first.uri());
            String mime = DownloadFileNames.mime(first.header("Content-Type"), name);
            if (mime.contains("mpegurl") || first.uri().getPath() != null && first.uri().getPath().toLowerCase(java.util.Locale.ROOT).endsWith(".m3u8"))
                throw hlsUnsupported();
            checkEncoding(first);
            InputStream originalBody = regularBody(first);
            control.check();
            try (ParcelFileDescriptor document = target.open(new Metadata(name, mime))) {
                FileDescriptor fd = document.getFileDescriptor();
                long offset = Os.lseek(fd, 0, OsConstants.SEEK_END);
                long length = length(first.header("Content-Length"));
                String tag = strongTag(first);
                String version = tag.isEmpty() || length < 0 ? "" : version(first.uri(), tag, length);
                if (offset > 0 && offset <= length && !version.isEmpty() && version.equals(target.version())) {
                    if (offset == length) {
                        progress.onProgress(offset, length);
                        return new Result(mime, length);
                    }
                    first.close();
                    try (HttpTransport.Response resumed = HttpTransport.open(source, source, headers, "bytes=" + offset + "-", tag, control)) {
                        if (resumed.status() == 200) {
                            checkEncoding(resumed);
                            String newMime = DownloadFileNames.mime(resumed.header("Content-Type"), name);
                            if (newMime.contains("mpegurl")) throw hlsUnsupported();
                            return restart(resumed, regularBody(resumed), fd, target, newMime, control, progress);
                        }
                        if (resumed.status() != 206) throw status(resumed.status());
                        if (!rangeMatches(resumed, offset, length) || !version.equals(version(resumed.uri(), strongTag(resumed), length)))
                            throw new DownloadException(DownloadException.Code.RESOURCE_CHANGED, "resumed document changed");
                        checkEncoding(resumed);
                        return write(resumed.body(), fd, offset, length, mime, control, progress);
                    }
                }
                return restart(first, originalBody, fd, target, mime, control, progress);
            } catch (ErrnoException failure) { throw storage(); }
        }
    }

    private static InputStream regularBody(HttpTransport.Response response) throws IOException {
        InputStream raw = response.body();
        if (raw == null) throw new IOException("missing body");
        PushbackInputStream body = new PushbackInputStream(raw, 16);
        byte[] prefix = new byte[16];
        int count = 0;
        while (count < prefix.length) {
            int n = body.read(prefix, count, prefix.length - count);
            if (n < 0) break;
            count += n;
        }
        String text = new String(prefix, 0, count, java.nio.charset.StandardCharsets.UTF_8);
        if (text.replaceFirst("^\uFEFF", "").trim().startsWith("#EXTM3U")) throw hlsUnsupported();
        body.unread(prefix, 0, count);
        return body;
    }

    private static Result restart(HttpTransport.Response response, InputStream body, FileDescriptor fd, Target target, String mime,
                                  DownloadEngine.Control control, DownloadEngine.Progress progress) throws IOException, ErrnoException {
        long length = length(response.header("Content-Length"));
        String tag = strongTag(response);
        target.recordVersion("");
        Os.ftruncate(fd, 0);
        Os.lseek(fd, 0, OsConstants.SEEK_SET);
        if (!tag.isEmpty() && length >= 0) target.recordVersion(version(response.uri(), tag, length));
        return write(body, fd, 0, length, mime, control, progress);
    }

    private static Result write(InputStream body, FileDescriptor fd, long offset, long total, String mime,
                                DownloadEngine.Control control, DownloadEngine.Progress progress) throws IOException, ErrnoException {
        if (body == null) throw new IOException("missing body");
        byte[] buffer = new byte[64 * 1024];
        long done = offset;
        progress.onProgress(done, total);
        try {
            while (true) {
                control.check();
                int n = body.read(buffer);
                if (n < 0) break;
                control.check();
                if (total >= 0 && n > total - done) throw new DownloadException(DownloadException.Code.SIZE_MISMATCH, "overlong response");
                for (int cursor = 0; cursor < n;) {
                    int wrote = Os.write(fd, buffer, cursor, n - cursor);
                    if (wrote <= 0) throw storage();
                    cursor += wrote;
                }
                done += n;
                progress.onProgress(done, total);
            }
            if (total >= 0 && done != total) throw new DownloadException(DownloadException.Code.SIZE_MISMATCH, "short response");
            return new Result(mime, done);
        } finally { Os.fsync(fd); }
    }

    private static boolean rangeMatches(HttpTransport.Response response, long offset, long total) {
        String value = response.header("Content-Range");
        if (value == null) return false;
        Matcher match = RANGE.matcher(value);
        return match.matches() && length(match.group(1)) == offset && length(match.group(2)) == total - 1 && length(match.group(3)) == total;
    }

    private static long length(String value) {
        try { return value == null ? -1 : Math.max(-1, Long.parseLong(value)); }
        catch (NumberFormatException invalid) { return -1; }
    }

    private static String strongTag(HttpTransport.Response response) {
        String tag = response.header("ETag");
        return tag != null && tag.length() <= 512 && tag.startsWith("\"") && tag.endsWith("\"") ? tag : "";
    }

    private static String version(URI uri, String tag, long length) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(uri.toASCIIString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP) + ":" + length + ":" + tag;
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static void checkEncoding(HttpTransport.Response response) throws IOException {
        String encoding = response.header("Content-Encoding");
        if (encoding != null && !encoding.equalsIgnoreCase("identity")) throw new DownloadException(DownloadException.Code.MALFORMED_RESPONSE, "unexpected content encoding");
    }
    private static IOException status(int status) { return new DownloadException(DownloadException.Code.HTTP_STATUS, Integer.toString(status)); }
    private static IOException storage() { return new DownloadException(DownloadException.Code.STORAGE, "document not writable"); }
    private static IOException hlsUnsupported() { return new DownloadException(DownloadException.Code.INVALID_SOURCE, "HLS requires separate storage"); }
}
