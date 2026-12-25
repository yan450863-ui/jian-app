package cn.jianapp.downloader.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;

/** Keeps the host API and header/redirect policy independent of browser playback. */
public final class HlsDownloader {
    private HlsDownloader() {}

    public static File download(URI source, Map<String, String> authorizedHeaders, File taskDir,
            DownloadEngine.Control control, DownloadEngine.Progress progress) throws IOException {
        Map<String, String> headers = new HashMap<>();
        if (authorizedHeaders != null) authorizedHeaders.forEach((name, value) -> {
            if (name != null && value != null) headers.put(name, value);
        });
        HlsVod vod = new HlsVod((target, offset, length, playlist) -> {
            String range = length < 0 ? null : "bytes=" + offset + "-" + (offset + length - 1);
            HttpTransport.Response response = HttpTransport.open(source, target, headers, range, null, control);
            return new HlsVod.Response() {
                public int status() { return response.status(); }
                public String header(String name) { return response.header(name); }
                public URI uri() { return response.uri(); }
                public InputStream body() { return response.body(); }
                public void close() { response.close(); }
            };
        }, null);
        return vod.download(source, headers, taskDir, control == null ? null : control::check,
                progress == null ? null : progress::onProgress);
    }
}
