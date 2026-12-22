package cn.jianapp.downloader.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Downloads a finite, ordinary HLS VOD into the folder shape understood by the
 * existing local M3U8 to MP4 converter.
 *
 * <p>The original playlist is never handed to the media engine. Remote URIs are
 * replaced by generated local names. Resume metadata contains only a digest of
 * the source, final manifest URIs, authorized headers and manifest bytes, plus
 * generated names, lengths and SHA-256 values. It contains no URL, Cookie,
 * Referer, User-Agent or response body.</p>
 */
public final class HlsVod {
    private static final int MAX_PLAYLIST_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PLAYLIST_LINES = 100_000;
    private static final int MAX_SEGMENTS = 20_000;
    private static final int MAX_RESOURCES = 30_000;
    private static final long MAX_RESOURCE_BYTES = 1L << 30;
    private static final long SPACE_MARGIN = 32L * 1024 * 1024;
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int MAX_REDIRECT_DEPTH = 3;
    private static final int MAX_ATTEMPTS = 3;
    private static final String STATE_MAGIC = "JIAN-HLS-STATE-1";
    private static final String STATE_NAME = "resume.dat";
    private static final String LOCAL_PLAYLIST = "index.m3u8";

    /** The host supplies HTTP or a verified byte range from its preview cache. */
    public interface Response extends java.io.Closeable {
        int status();
        String header(String name);
        URI uri();
        InputStream body();
    }
    public interface Transport {
        Response open(URI target, long offset, long length, boolean playlist) throws IOException;
        default void onMediaPlaylist(URI uri, byte[] bytes) {}
    }
    public interface Control { void check() throws InterruptedIOException; }
    public interface Progress { void onProgress(long downloaded, long total); }

    private final Transport transport;
    private final URI preferredVariant;

    public HlsVod(Transport transport, URI preferredVariant) {
        this.transport = java.util.Objects.requireNonNull(transport);
        this.preferredVariant = preferredVariant;
    }

    /**
     * Downloads or resumes a VOD playlist.
     *
     * @param source user-authorized HTTP(S) master or media playlist
     * @param authorizedHeaders user-authorized headers for the original origin
     * @param taskDir private task directory owned by the downloader
     * @param control cancellation and interruption checks
     * @param progress byte progress; total is {@code -1} while unknown
     * @return local playlist at {@code taskDir/hls/index.m3u8}
     */
    public File download(
            URI source,
            Map<String, String> authorizedHeaders,
            File taskDir,
            Control control,
            Progress progress) throws IOException {
        validateSource(source);
        if (taskDir == null) throw new IOException("下载任务目录无效。");
        if (!taskDir.isDirectory() && !taskDir.mkdirs() && !taskDir.isDirectory()) {
            throw new IOException("无法建立下载任务目录。");
        }

        File hlsDir = checkedChild(taskDir, "hls");
        if (!hlsDir.isDirectory() && !hlsDir.mkdirs() && !hlsDir.isDirectory()) {
            throw new IOException("无法建立 HLS 下载目录。");
        }

        Map<String, String> headers = copyHeaders(authorizedHeaders);
        check(control);

        ByteArrayOutputStream chain = new ByteArrayOutputStream();
        appendDigestIdentity(chain, source);
        appendDigestHeaders(chain, headers);
        URI mediaUri = source;
        URI mediaFinalUri = source;
        byte[] mediaBytes = null;
        for (int depth = 0; depth < MAX_REDIRECT_DEPTH; depth++) {
            PlaylistFetch fetched = fetchPlaylist(mediaUri, control);
            appendDigestField(chain, fetched.uri.toASCIIString());
            appendDigestInput(chain, fetched.bytes);
            String text = playlistText(fetched.bytes);
            if (isMaster(text)) {
                if (depth + 1 >= MAX_REDIRECT_DEPTH) {
                    throw new IOException("HLS 多级清单嵌套过深。");
                }
                mediaUri = selectVariant(fetched.uri, text, control);
            } else {
                mediaBytes = fetched.bytes;
                mediaFinalUri = fetched.uri;
                break;
            }
        }
        if (mediaBytes == null) throw new IOException("没有找到可下载的 HLS 媒体清单。");

        String mediaText = playlistText(mediaBytes);
        ParsedMedia parsed = parseMedia(mediaFinalUri, mediaText);
        transport.onMediaPlaylist(mediaFinalUri, mediaBytes);
        String fingerprint = hex(digest(chain.toByteArray()));

        ResumeState state = loadResumeState(hlsDir, fingerprint, parsed.resources);
        if (state == null) {
            clearHlsDirectory(hlsDir);
            state = new ResumeState(fingerprint);
        }

        long total = parsed.knownTotal();
        long downloaded = state.completedBytes();
        notifyProgress(progress, downloaded, total);

        for (Resource resource : parsed.resources.values()) {
            check(control);
            File target = checkedChild(hlsDir, resource.name);
            StateEntry previous = state.entries.get(resource.name);
            if (previous != null && previous.matches(resource)) {
                if (target.isFile() && previous.verify(target, control)) {
                    resource.length = previous.length;
                    long known = parsed.knownTotal();
                    if (known >= 0) total = known;
                    notifyProgress(progress, state.completedBytes(), total);
                    continue;
                }
            }

            deleteQuietly(target);
            state.entries.remove(resource.name);
            File partial = checkedChild(hlsDir, resource.name + ".part");
            deleteQuietly(partial);

            DownloadResult result = fetchResource(
                    resource, hlsDir, partial, control, progress, state, total);
            resource.length = result.length;
            moveAtomically(partial, target);
            StateEntry entry = new StateEntry(resource.name, result.length, result.sha256);
            state.entries.put(resource.name, entry);
            writeResumeState(hlsDir, state);

            long known = parsed.knownTotal();
            if (known >= 0) total = known;
            downloaded = state.completedBytes();
            notifyProgress(progress, downloaded, total);
        }

        check(control);
        File playlistPart = checkedChild(hlsDir, LOCAL_PLAYLIST + ".part");
        writeUtf8(playlistPart, parsed.localPlaylist);
        File playlist = checkedChild(hlsDir, LOCAL_PLAYLIST);
        moveAtomically(playlistPart, playlist);
        if (total >= 0) notifyProgress(progress, total, total);
        return playlist;
    }

    private PlaylistFetch fetchPlaylist(
            URI target,
            Control control) throws IOException {
        check(control);
        try (Response response = transport.open(target, 0, -1, true)) {
            if (response.status() != 200) {
                throw new IOException("无法读取 HLS 清单（HTTP " + response.status() + "）。");
            }
            long declared = parseNonNegativeLong(response.header("Content-Length"));
            if (declared > MAX_PLAYLIST_BYTES) {
                throw new IOException("M3U8 清单超过 2 MB，暂不支持。");
            }
            byte[] bytes = readLimited(response.body(), MAX_PLAYLIST_BYTES, control);
            if (declared >= 0 && bytes.length != declared) {
                throw new IOException("M3U8 清单下载不完整。");
            }
            URI finalUri = response.uri();
            return new PlaylistFetch(bytes, finalUri == null ? target : finalUri);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            // Do not retain a transport exception that might include a sensitive URL.
            throw new IOException("读取 HLS 清单失败。");
        }
    }

    private DownloadResult fetchResource(
            Resource resource,
            File hlsDir,
            File partial,
            Control control,
            Progress progress,
            ResumeState state,
            long reportedTotal) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            check(control);
            try {
                return fetchResourceOnce(
                        resource, hlsDir, partial,
                        control, progress, state, reportedTotal);
            } catch (InterruptedIOException e) {
                deleteQuietly(partial);
                throw e;
            } catch (RetryableHttpException e) {
                last = new IOException("HLS 资源暂时无法下载（HTTP " + e.status + "）。");
            } catch (IOException e) {
                last = new IOException("HLS 资源下载失败。");
            }
            deleteQuietly(partial);
            if (attempt < MAX_ATTEMPTS) waitBeforeRetry(attempt, control);
        }
        throw last == null ? new IOException("HLS 资源下载失败。") : last;
    }

    private DownloadResult fetchResourceOnce(
            Resource resource,
            File hlsDir,
            File partial,
            Control control,
            Progress progress,
            ResumeState state,
            long reportedTotal) throws IOException {
        try (Response response = transport.open(resource.uri,
                resource.hasRange() ? resource.offset : 0, resource.length, false)) {
            int status = response.status();
            if (status >= 500 || status == 408 || status == 429) {
                throw new RetryableHttpException(status);
            }
            if (resource.hasRange()) {
                if (status != 206) {
                    throw new IOException("服务器没有按要求提供 HLS 字节范围。");
                }
                validateContentRange(response.header("Content-Range"), resource);
            } else if (status != 200) {
                throw new IOException("HLS 资源请求失败（HTTP " + status + "）。");
            }

            long declared = parseNonNegativeLong(response.header("Content-Length"));
            if (resource.hasRange() && declared >= 0 && declared != resource.length) {
                throw new IOException("HLS 字节范围长度不一致。");
            }
            if (declared > MAX_RESOURCE_BYTES) {
                throw new IOException("HLS 单个资源超过 1 GB，暂不支持。");
            }
            if (resource.hasRange()) ensureSpace(hlsDir, resource.length);
            else ensureSpace(hlsDir, 0);

            MessageDigest hash = sha256Digest();
            long length = 0;
            byte[] buffer = new byte[BUFFER_SIZE];
            try (InputStream input = response.body();
                 FileOutputStream output = new FileOutputStream(partial, false)) {
                if (input == null) throw new IOException("HLS 资源没有响应内容。");
                int count;
                while ((count = input.read(buffer)) != -1) {
                    check(control);
                    if (count == 0) continue;
                    if (length > MAX_RESOURCE_BYTES - count) {
                        throw new IOException("HLS 单个资源超过 1 GB，暂不支持。");
                    }
                    if (resource.hasRange() && length > resource.length - count) {
                        throw new IOException("HLS 字节范围响应超过清单长度。");
                    }
                    ensureSpace(hlsDir, 0);
                    output.write(buffer, 0, count);
                    hash.update(buffer, 0, count);
                    length += count;
                    long base = state.completedBytes();
                    long total = reportedTotal;
                    notifyProgress(progress, safeAdd(base, length), total);
                }
                output.getFD().sync();
            }
            if (length == 0) throw new IOException("HLS 资源为空。");
            if (resource.hasRange() && length != resource.length) {
                throw new IOException("HLS 字节范围下载不完整。");
            }
            if (declared >= 0 && length != declared) {
                throw new IOException("HLS 资源下载不完整。");
            }
            return new DownloadResult(length, hex(hash.digest()));
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            if (e instanceof RetryableHttpException) throw e;
            // Never propagate a transport message that can contain a URL.
            throw new IOException("HLS 资源下载失败。");
        }
    }

    private static void validateContentRange(String value, Resource resource) throws IOException {
        if (value == null) throw new IOException("HLS 字节范围响应缺少 Content-Range。");
        String trimmed = value.trim();
        if (!trimmed.startsWith("bytes ")) {
            throw new IOException("HLS 字节范围响应无效。");
        }
        int slash = trimmed.indexOf('/');
        int dash = trimmed.indexOf('-', 6);
        if (slash <= 0 || dash <= 6 || slash < dash) {
            throw new IOException("HLS 字节范围响应无效。");
        }
        long start = parseNonNegativeLong(trimmed.substring(6, dash));
        long end = parseNonNegativeLong(trimmed.substring(dash + 1, slash));
        if (start != resource.offset || end != resource.end()) {
            throw new IOException("HLS 字节范围响应与清单不一致。");
        }
        String totalText = trimmed.substring(slash + 1).trim();
        if (!totalText.equals("*") && parseNonNegativeLong(totalText) < 0) {
            throw new IOException("HLS 字节范围总长度无效。");
        }
    }

    private static ParsedMedia parseMedia(URI mediaUri, String text)
            throws IOException {
        String[] lines = text.split("\\r?\\n", -1);
        if (lines.length > MAX_PLAYLIST_LINES) throw new IOException("M3U8 清单行数过多。");
        StringBuilder local = new StringBuilder(text.length());
        LinkedHashMap<String, Resource> resources = new LinkedHashMap<>();
        Map<String, Resource> byRemote = new HashMap<>();
        URI lastRangeUri = null;
        long lastRangeNext = -1;
        ByteRange pendingRange = null;
        boolean pendingSegment = false;
        boolean ended = false;
        int segmentCount = 0;

        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String tag = tagName(line);

            if (tag.equals("#EXTINF")) {
                if (pendingSegment) throw new IOException("M3U8 清单缺少片段路径。");
                double duration;
                try {
                    duration = Double.parseDouble(value(line).split(",", 2)[0]);
                } catch (RuntimeException e) {
                    throw new IOException("M3U8 清单中的片段时长无效。");
                }
                if (!Double.isFinite(duration) || duration <= 0) {
                    throw new IOException("M3U8 清单中的片段时长无效。");
                }
                pendingSegment = true;
                local.append(line).append('\n');
                continue;
            }

            if (!line.startsWith("#")) {
                if (!pendingSegment) throw new IOException("M3U8 清单片段顺序无效。");
                if (ended) throw new IOException("M3U8 结束标记后仍有片段。");
                if (++segmentCount > MAX_SEGMENTS) {
                    throw new IOException("M3U8 片段超过 20000 个，暂不支持。");
                }
                URI uri = resolve(mediaUri, line);
                ByteRange range = pendingRange;
                if (range != null && range.offset < 0) {
                    if (lastRangeUri == null || !lastRangeUri.equals(uri) || lastRangeNext < 0) {
                        throw new IOException("M3U8 隐式字节范围缺少可用的前一片段。");
                    }
                    range = new ByteRange(range.length, lastRangeNext);
                }
                Resource resource = registerResource(
                        resources, byRemote, uri, range, false, segmentCount);
                if (range != null) {
                    lastRangeUri = uri;
                    lastRangeNext = range.offset + range.length;
                } else {
                    lastRangeUri = null;
                    lastRangeNext = -1;
                }
                local.append(resource.name).append('\n');
                pendingRange = null;
                pendingSegment = false;
                continue;
            }

            switch (tag) {
                case "#EXT-X-BYTERANGE": {
                    if (!pendingSegment || pendingRange != null) {
                        throw new IOException("M3U8 字节范围标签位置无效。");
                    }
                    ByteRange range = parseRange(value(line), true);
                    if (range == null) throw new IOException("M3U8 字节范围无效。");
                    pendingRange = range;
                    break;
                }
                case "#EXT-X-MAP": {
                    Map<String, String> attrs = parseAttributes(value(line));
                    String uriText = attrs.get("URI");
                    if (uriText == null || uriText.isEmpty()) {
                        throw new IOException("M3U8 初始化片段缺少路径。");
                    }
                    URI uri = resolve(mediaUri, uriText);
                    ByteRange range = parseRange(attrs.get("BYTERANGE"), false);
                    Resource resource = registerResource(
                            resources, byRemote, uri, range, true, resources.size() + 1);
                    // Each generated file contains exactly the requested range.
                    // Keeping BYTERANGE would make FFmpeg range a second time
                    // inside the small local file.
                    local.append("#EXT-X-MAP:URI=\"").append(resource.name).append("\"\n");
                    break;
                }
                case "#EXT-X-KEY": {
                    Map<String, String> attrs = parseAttributes(value(line));
                    String method = attrs.get("METHOD");
                    if (!"NONE".equals(method)) {
                        throw new IOException("仅支持未加密的普通 M3U8；已拒绝密钥或 DRM。");
                    }
                    local.append("#EXT-X-KEY:METHOD=NONE\n");
                    break;
                }
                case "#EXT-X-ENDLIST":
                    ended = true;
                    local.append(line).append('\n');
                    break;
                case "#EXT-X-GAP":
                case "#EXT-X-SKIP":
                case "#EXT-X-PART":
                case "#EXT-X-PART-INF":
                case "#EXT-X-PRELOAD-HINT":
                case "#EXT-X-RENDITION-REPORT":
                case "#EXT-X-SERVER-CONTROL":
                case "#EXT-X-DEFINE":
                case "#EXT-X-I-FRAMES-ONLY":
                    throw new IOException("M3U8 包含缺失片段、低延迟直播或变量引用，暂不支持。");
                default:
                    if (line.contains("URI=") || line.contains("URI =")) {
                        throw new IOException("M3U8 包含无法本地化的外部文件引用。");
                    }
                    if (isPreservedTag(tag)) local.append(line).append('\n');
                    break;
            }
        }
        if (!ended) throw new IOException("M3U8 没有结束标记，可能是直播或未完成清单。");
        if (pendingSegment || pendingRange != null) {
            throw new IOException("M3U8 清单缺少完整的片段路径。");
        }
        if (segmentCount == 0) throw new IOException("M3U8 清单没有视频片段。");
        if (resources.isEmpty() || resources.size() > MAX_RESOURCES) {
            throw new IOException("M3U8 资源数量无效。");
        }
        return new ParsedMedia(local.toString(), resources);
    }

    private static boolean isMaster(String text) {
        for (String raw : text.split("\\r?\\n", -1)) {
            if (tagName(raw.trim()).equals("#EXT-X-STREAM-INF")) return true;
        }
        return false;
    }

    private URI selectVariant(
            URI masterUri,
            String text,
            Control control) throws IOException {
        String[] lines = text.split("\\r?\\n", -1);
        if (lines.length > MAX_PLAYLIST_LINES) throw new IOException("M3U8 清单行数过多。");

        Set<String> externalAudioGroups = new HashSet<>();
        for (String raw : lines) {
            String line = raw.trim();
            if (tagName(line).equals("#EXT-X-SESSION-KEY")) throw new IOException("不支持加密清单。");
            if (!tagName(line).equals("#EXT-X-MEDIA")) continue;
            Map<String, String> attrs = parseAttributes(value(line));
            if ("AUDIO".equalsIgnoreCase(attrs.get("TYPE"))
                    && attrs.get("URI") != null
                    && !attrs.get("URI").isEmpty()) {
                String group = attrs.get("GROUP-ID");
                if (group != null) externalAudioGroups.add(group);
            }
        }

        List<Variant> variants = new ArrayList<>();
        Map<String, String> pending = null;
        for (String raw : lines) {
            check(control);
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String tag = tagName(line);
            if (tag.equals("#EXT-X-STREAM-INF")) {
                pending = parseAttributes(value(line));
                continue;
            }
            if (line.startsWith("#")) continue;
            if (pending == null) continue;
            String bandwidthText = pending.get("BANDWIDTH");
            long bandwidth = parseNonNegativeLong(bandwidthText);
            if (bandwidth < 0) bandwidth = 0;
            String audio = pending.get("AUDIO");
            boolean needsExternalAudio = audio != null && externalAudioGroups.contains(audio);
            variants.add(new Variant(bandwidth, resolve(masterUri, line), needsExternalAudio));
            pending = null;
        }
        if (pending != null) throw new IOException("HLS 多画质清单缺少媒体路径。");
        if (variants.isEmpty()) throw new IOException("HLS 多画质清单没有可选媒体。");

        if (preferredVariant != null) {
            for (Variant variant : variants) {
                if (variant.uri.equals(preferredVariant) && !variant.needsExternalAudio) return variant.uri;
            }
            throw new IOException("已选画质不可用或使用独立音轨。");
        }
        Variant selected = null;
        for (Variant variant : variants) {
            if (!variant.needsExternalAudio
                    && (selected == null || variant.bandwidth > selected.bandwidth)) {
                selected = variant;
            }
        }
        if (selected == null) {
            throw new IOException("最高画质使用独立音轨，现有本地转换器无法无损合并。");
        }
        return selected.uri;
    }

    private static Resource registerResource(
            LinkedHashMap<String, Resource> resources,
            Map<String, Resource> byRemote,
            URI uri,
            ByteRange range,
            boolean init,
            int sequence) {
        String key = uri.toASCIIString() + '\n'
                + (range == null ? "" : range.offset + ":" + range.length);
        Resource existing = byRemote.get(key);
        if (existing != null) return existing;
        String prefix = init ? "init_" : "segment_";
        String name = String.format(Locale.ROOT, "%s%05d%s", prefix, sequence,
                safeExtension(uri, init));
        Resource resource = new Resource(
                uri, name, range == null ? -1 : range.offset,
                range == null ? -1 : range.length);
        resources.put(name, resource);
        byRemote.put(key, resource);
        return resource;
    }

    private static ResumeState loadResumeState(
            File hlsDir, String fingerprint, LinkedHashMap<String, Resource> resources) {
        File stateFile = new File(hlsDir, STATE_NAME);
        if (!stateFile.isFile()) return null;
        try {
            String text = new String(Files.readAllBytes(stateFile.toPath()), StandardCharsets.UTF_8);
            String[] lines = text.split("\\r?\\n", -1);
            int lineCount = lines.length;
            if (lineCount > 0 && lines[lineCount - 1].isEmpty()) lineCount--;
            if (lineCount < 3 || !STATE_MAGIC.equals(lines[0])
                    || !fingerprint.equals(lines[1])) return null;
            ResumeState state = new ResumeState(fingerprint);
            int count = Integer.parseInt(lines[2]);
            if (count < 0 || count > resources.size() || lineCount != count + 3) return null;
            Set<String> seen = new HashSet<>();
            for (int i = 3; i < lineCount; i++) {
                String[] parts = lines[i].split("\\t", -1);
                if (parts.length != 3 || !seen.add(parts[0])) return null;
                Resource resource = resources.get(parts[0]);
                if (resource == null || !safeGeneratedName(parts[0])) return null;
                long length = Long.parseLong(parts[1]);
                if (length <= 0 || length > MAX_RESOURCE_BYTES
                        || !parts[2].matches("[0-9a-f]{64}")) return null;
                if (resource.hasRange() && length != resource.length) return null;
                state.entries.put(parts[0], new StateEntry(parts[0], length, parts[2]));
            }
            return state;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void writeResumeState(File hlsDir, ResumeState state) throws IOException {
        StringBuilder text = new StringBuilder();
        text.append(STATE_MAGIC).append('\n')
                .append(state.fingerprint).append('\n')
                .append(state.entries.size()).append('\n');
        for (StateEntry entry : state.entries.values()) {
            text.append(entry.name).append('\t')
                    .append(entry.length).append('\t')
                    .append(entry.sha256).append('\n');
        }
        File part = new File(hlsDir, STATE_NAME + ".tmp");
        File target = new File(hlsDir, STATE_NAME);
        writeUtf8(part, text.toString());
        moveAtomically(part, target);
    }

    private static void appendDigestInput(ByteArrayOutputStream chain, byte[] bytes)
            throws IOException {
        if (chain.size() + bytes.length + 1 > 5 * 1024 * 1024) {
            throw new IOException("HLS 清单链超过安全限制。");
        }
        chain.write(bytes);
        chain.write('\n');
    }

    private static void appendDigestIdentity(ByteArrayOutputStream chain, URI source)
            throws IOException {
        appendDigestField(chain, source.toASCIIString());
    }

    private static void appendDigestHeaders(
            ByteArrayOutputStream chain, Map<String, String> headers) throws IOException {
        List<Map.Entry<String, String>> ordered = new ArrayList<>(headers.entrySet());
        ordered.sort((left, right) -> {
            int byKey = left.getKey().compareTo(right.getKey());
            return byKey != 0 ? byKey : left.getValue().compareTo(right.getValue());
        });
        appendDigestField(chain, Integer.toString(ordered.size()));
        for (Map.Entry<String, String> entry : ordered) {
            appendDigestField(chain, entry.getKey());
            appendDigestField(chain, entry.getValue());
        }
    }

    private static void appendDigestField(ByteArrayOutputStream chain, String value)
            throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 16 * 1024 * 1024 || chain.size() > 5 * 1024 * 1024 - 4 - bytes.length) {
            throw new IOException("HLS 清单链超过安全限制。");
        }
        chain.write((bytes.length >>> 24) & 0xff);
        chain.write((bytes.length >>> 16) & 0xff);
        chain.write((bytes.length >>> 8) & 0xff);
        chain.write(bytes.length & 0xff);
        chain.write(bytes);
    }

    private static String playlistText(byte[] bytes) throws IOException {
        String text = new String(bytes, StandardCharsets.UTF_8).replace("\uFEFF", "");
        if (!text.trim().startsWith("#EXTM3U")) throw new IOException("这不是有效的 M3U8 清单。");
        return text;
    }

    private static URI resolve(URI base, String reference) throws IOException {
        if (reference == null || reference.isEmpty() || reference.indexOf('\0') >= 0) {
            throw new IOException("M3U8 资源路径无效。");
        }
        try {
            URI uri = base.resolve(new URI(reference));
            validateSource(uri);
            if (uri.getRawFragment() != null) throw new IOException("M3U8 资源路径包含片段标识。");
            return uri;
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IOException("M3U8 资源路径无效。");
        }
    }

    private static void validateSource(URI uri) throws IOException {
        if (uri == null || !uri.isAbsolute()) throw new IOException("HLS 地址无效。");
        String scheme = uri.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
            throw new IOException("仅支持 HTTP 或 HTTPS M3U8。");
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new IOException("HLS 地址缺少有效主机名。");
        }
        if (uri.getUserInfo() != null) {
            throw new IOException("HLS 地址不应包含明文账号信息。");
        }
    }

    private static Map<String, String> copyHeaders(Map<String, String> headers) {
        Map<String, String> copy = new HashMap<>();
        if (headers == null) return copy;
        for (Map.Entry<String, String> item : headers.entrySet()) {
            if (item.getKey() != null && item.getValue() != null) {
                copy.put(item.getKey(), item.getValue());
            }
        }
        return copy;
    }

    private static Map<String, String> parseAttributes(String text) {
        Map<String, String> attrs = new LinkedHashMap<>();
        if (text == null) return attrs;
        int start = 0;
        boolean quoted = false;
        for (int i = 0; i <= text.length(); i++) {
            char c = i == text.length() ? ',' : text.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == ',' && !quoted) {
                addAttribute(attrs, text.substring(start, i));
                start = i + 1;
            }
        }
        return attrs;
    }

    private static void addAttribute(Map<String, String> attrs, String piece) {
        int equals = piece.indexOf('=');
        if (equals <= 0) return;
        String key = piece.substring(0, equals).trim().toUpperCase(Locale.ROOT);
        String value = piece.substring(equals + 1).trim();
        if (value.length() >= 2 && value.charAt(0) == '"'
                && value.charAt(value.length() - 1) == '"') {
            value = value.substring(1, value.length() - 1);
        }
        attrs.put(key, value);
    }

    private static ByteRange parseRange(String value, boolean allowImplicitOffset)
            throws IOException {
        if (value == null || value.isEmpty()) return null;
        String range = value.trim();
        int at = range.indexOf('@');
        String lengthText = at < 0 ? range : range.substring(0, at);
        String offsetText = at < 0 ? null : range.substring(at + 1);
        long length = parseNonNegativeLong(lengthText);
        long offset = offsetText == null ? -1 : parseNonNegativeLong(offsetText);
        if (length <= 0 || length > MAX_RESOURCE_BYTES
                || (offsetText != null && offset < 0)
                || (offset < 0 && !allowImplicitOffset)) {
            throw new IOException("M3U8 字节范围无效。");
        }
        if (offset >= 0 && offset > Long.MAX_VALUE - length) {
            throw new IOException("M3U8 字节范围溢出。");
        }
        return new ByteRange(length, offset);
    }

    private static byte[] readLimited(
            InputStream input,
            int limit,
            Control control) throws IOException {
        if (input == null) throw new IOException("响应没有内容。");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) {
            check(control);
            if (count == 0) continue;
            if (output.size() > limit - count) throw new IOException("清单超过大小限制。");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static void ensureSpace(File directory, long required) throws IOException {
        long usable = directory.getUsableSpace();
        long margin = required > Long.MAX_VALUE - SPACE_MARGIN
                ? Long.MAX_VALUE : required + SPACE_MARGIN;
        if (usable >= 0 && usable < margin) {
            throw new IOException("手机可用空间不足，请清理空间后重试。");
        }
    }

    private static void waitBeforeRetry(int attempt, Control control)
            throws InterruptedIOException {
        long delay = 250L * (1L << (attempt - 1));
        long deadline = System.currentTimeMillis() + delay;
        while (System.currentTimeMillis() < deadline) {
            check(control);
            try {
                Thread.sleep(Math.min(100L, deadline - System.currentTimeMillis()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("HLS 下载已停止。");
            }
        }
    }

    private static void notifyProgress(
            Progress progress, long downloaded, long total) {
        if (progress != null) progress.onProgress(downloaded, total);
    }

    private static void check(Control control) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("HLS 下载已停止。");
        }
        if (control != null) control.check();
    }

    private static void clearHlsDirectory(File directory) throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("无法清理 HLS 下载目录。");
        for (File child : children) {
            deleteTree(child);
        }
    }

    private static void deleteTree(File file) throws IOException {
        if (Files.isSymbolicLink(file.toPath())) {
            Files.deleteIfExists(file.toPath());
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) throw new IOException("无法清理 HLS 临时文件。");
            for (File child : children) deleteTree(child);
        }
        Files.deleteIfExists(file.toPath());
    }

    private static File checkedChild(File parent, String name) throws IOException {
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
                || name.equals(".") || name.equals("..") || name.indexOf('\0') >= 0) {
            throw new IOException("下载文件名无效。");
        }
        String parentPath = parent.getCanonicalPath();
        File child = new File(parent, name).getCanonicalFile();
        if (!child.getPath().startsWith(parentPath + File.separator)) {
            throw new IOException("下载文件路径越界。");
        }
        return child;
    }

    private static void moveAtomically(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeUtf8(File target, String text) throws IOException {
        try (Writer writer = new OutputStreamWriter(
                new FileOutputStream(target, false), StandardCharsets.UTF_8)) {
            writer.write(text);
        }
    }

    private static String safeExtension(URI uri, boolean init) {
        String path = uri.getPath();
        if (path != null) {
            int slash = path.lastIndexOf('/');
            int dot = path.lastIndexOf('.');
            if (dot > slash && dot + 1 < path.length()) {
                String extension = path.substring(dot + 1);
                if (extension.matches("[A-Za-z0-9]{1,8}")) {
                    return "." + extension.toLowerCase(Locale.ROOT);
                }
            }
        }
        return init ? ".mp4" : ".bin";
    }

    private static boolean safeGeneratedName(String name) {
        return name.matches("(?:segment|init)_[0-9]{5,6}\\.[a-z0-9]{1,8}");
    }

    private static boolean isPreservedTag(String tag) {
        switch (tag) {
            case "#EXTM3U":
            case "#EXT-X-VERSION":
            case "#EXT-X-TARGETDURATION":
            case "#EXT-X-MEDIA-SEQUENCE":
            case "#EXT-X-DISCONTINUITY-SEQUENCE":
            case "#EXT-X-PLAYLIST-TYPE":
            case "#EXT-X-INDEPENDENT-SEGMENTS":
            case "#EXT-X-DISCONTINUITY":
            case "#EXT-X-PROGRAM-DATE-TIME":
                return true;
            default:
                return false;
        }
    }

    private static String tagName(String line) {
        if (!line.startsWith("#")) return "";
        int colon = line.indexOf(':');
        return colon < 0 ? line : line.substring(0, colon);
    }

    private static String value(String line) {
        int colon = line.indexOf(':');
        return colon < 0 ? "" : line.substring(colon + 1);
    }

    private static long parseNonNegativeLong(String text) {
        if (text == null) return -1;
        try {
            long value = Long.parseLong(text.trim());
            return value >= 0 ? value : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long safeAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static MessageDigest sha256Digest() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("当前系统不支持 SHA-256。");
        }
    }

    private static byte[] digest(byte[] bytes) throws IOException {
        return sha256Digest().digest(bytes);
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) text.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return text.toString();
    }

    private static void deleteQuietly(File file) {
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException ignored) {
        }
    }

    private static final class Variant {
        final long bandwidth;
        final URI uri;
        final boolean needsExternalAudio;

        Variant(long bandwidth, URI uri, boolean needsExternalAudio) {
            this.bandwidth = bandwidth;
            this.uri = uri;
            this.needsExternalAudio = needsExternalAudio;
        }
    }

    private static final class ByteRange {
        final long length;
        final long offset;

        ByteRange(long length, long offset) {
            this.length = length;
            this.offset = offset;
        }

        long end() {
            return offset + length - 1;
        }
    }

    private static final class Resource {
        final URI uri;
        final String name;
        final long offset;
        long length;

        Resource(URI uri, String name, long offset, long length) {
            this.uri = uri;
            this.name = name;
            this.offset = offset;
            this.length = length;
        }

        boolean hasRange() {
            return offset >= 0;
        }

        long end() {
            return offset + length - 1;
        }
    }

    private static final class ParsedMedia {
        final String localPlaylist;
        final LinkedHashMap<String, Resource> resources;

        ParsedMedia(String localPlaylist, LinkedHashMap<String, Resource> resources) {
            this.localPlaylist = localPlaylist;
            this.resources = resources;
        }

        long knownTotal() {
            long total = 0;
            for (Resource resource : resources.values()) {
                if (resource.length < 0) return -1;
                if (total > Long.MAX_VALUE - resource.length) return -1;
                total += resource.length;
            }
            return total;
        }
    }

    private static final class ResumeState {
        final String fingerprint;
        final LinkedHashMap<String, StateEntry> entries = new LinkedHashMap<>();

        ResumeState(String fingerprint) {
            this.fingerprint = fingerprint;
        }

        long completedBytes() {
            long total = 0;
            for (StateEntry entry : entries.values()) total = safeAdd(total, entry.length);
            return total;
        }
    }

    private static final class StateEntry {
        final String name;
        final long length;
        final String sha256;

        StateEntry(String name, long length, String sha256) {
            this.name = name;
            this.length = length;
            this.sha256 = sha256;
        }

        boolean matches(Resource resource) {
            return resource.length < 0 || resource.length == length;
        }

        boolean verify(File file, Control control) throws IOException {
            if (!file.isFile() || file.length() != length) return false;
            try (InputStream input = new FileInputStream(file)) {
                MessageDigest digest = sha256Digest();
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    check(control);
                    if (count > 0) digest.update(buffer, 0, count);
                }
                return sha256.equals(hex(digest.digest()));
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                return false;
            }
        }
    }

    private static final class DownloadResult {
        final long length;
        final String sha256;

        DownloadResult(long length, String sha256) {
            this.length = length;
            this.sha256 = sha256;
        }
    }

    private static final class PlaylistFetch {
        final byte[] bytes;
        final URI uri;

        PlaylistFetch(byte[] bytes, URI uri) {
            this.bytes = bytes;
            this.uri = uri;
        }
    }

    private static final class RetryableHttpException extends IOException {
        private static final long serialVersionUID = 1L;
        final int status;

        RetryableHttpException(int status) {
            this.status = status;
        }
    }
}
