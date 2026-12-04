package cn.jianapp.downloader.core;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resumable HTTP download engine.
 *
 * <p>The public API deliberately uses no Android classes so the state machine can be
 * exercised with plain Java tests. The Android service owns scheduling, durable queue
 * state, notifications, and the two-task concurrency limit.</p>
 */
public final class DownloadEngine {
    private static final int MAX_SEGMENTS = 4;
    private static final long MIN_SEGMENTED_BYTES = 4L * 1024L * 1024L;
    private static final int BUFFER_BYTES = 64 * 1024;
    private static final long CHECKPOINT_BYTES = 512L * 1024L;
    private static final long SPACE_SAFETY_BYTES = 1024L * 1024L;
    private static final int SEGMENT_ATTEMPTS = 3;
    private static final int SINGLE_ATTEMPTS = 2;
    private static final String META_NAME = "download.meta";
    private static final String STATE_NAME = "segments.state";
    private static final String COMPLETE_NAME = "complete.bin";
    private static final String COMPLETE_PART_NAME = "complete.part";
    private static final String COMPLETE_TMP_NAME = "complete.tmp";
    private static final String SINGLE_PART_NAME = "single.part";
    private static final Pattern CONTENT_RANGE = Pattern.compile(
            "^\\s*bytes\\s+(\\d+)-(\\d+)/(\\d+)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNSATISFIED_RANGE = Pattern.compile(
            "^\\s*bytes\\s+\\*/(\\d+)\\s*$", Pattern.CASE_INSENSITIVE);

    private DownloadEngine() {}

    public static Result download(
            URI source,
            Map<String, String> authorizedHeaders,
            File taskDir,
            Control control,
            Progress progress) throws IOException {
        if (taskDir == null) {
            throw new DownloadException(DownloadException.Code.STORAGE, "missing task directory");
        }
        if (control == null) {
            control = new Control();
        }
        if (progress == null) {
            progress = (downloaded, total) -> {};
        }
        HttpTransport.validateHttpUri(source);
        ensureDirectory(taskDir);
        Map<String, String> headers =
                authorizedHeaders == null ? Collections.emptyMap() : authorizedHeaders;
        Inspection inspection = inspect(source, headers, control);
        String resourceKey = resourceKey(source, headers, inspection.finalUriHash);
        boolean forceSingle = false;
        int rangeRejections = 0;
        int resourceRetries = 0;
        while (true) {
            control.check();
            try {
                if (!forceSingle && inspection.resumable()) {
                    return downloadSegmented(
                            source, headers, taskDir, resourceKey, inspection, control, progress);
                }
                return downloadSingle(
                        source, headers, taskDir, resourceKey,
                        forceSingle ? inspection.asSingle() : inspection, control, progress);
            } catch (DownloadException e) {
                if (e.code() == DownloadException.Code.RESOURCE_CHANGED
                        && resourceRetries == 0) {
                    resourceRetries++;
                    clean(taskDir);
                    inspection = inspect(source, headers, control);
                    resourceKey = resourceKey(source, headers, inspection.finalUriHash);
                    continue;
                }
                if (e.code() == DownloadException.Code.RANGE_UNAVAILABLE && !forceSingle) {
                    clean(taskDir);
                    if (rangeRejections == 0) {
                        inspection = inspect(source, headers, control);
                        resourceKey = resourceKey(source, headers, inspection.finalUriHash);
                    }
                    if (inspection.resumable() && rangeRejections == 0) {
                        rangeRejections++;
                        continue;
                    }
                    forceSingle = true;
                    inspection = inspection.asSingle();
                    continue;
                }
                throw e;
            }
        }
    }

    /** Removes only files owned by this engine inside a task directory. */
    public static void clean(File taskDir) throws IOException {
        if (taskDir == null || !taskDir.exists()) {
            return;
        }
        delete(new File(taskDir, META_NAME));
        delete(new File(taskDir, STATE_NAME));
        delete(new File(taskDir, COMPLETE_NAME));
        delete(new File(taskDir, COMPLETE_PART_NAME));
        delete(new File(taskDir, COMPLETE_TMP_NAME));
        delete(new File(taskDir, SINGLE_PART_NAME));
        File[] children = taskDir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isFile() && child.getName().matches("segment-\\d{3}\\.part")) {
                    delete(child);
                }
            }
        }
    }

    private static Inspection inspect(
            URI source,
            Map<String, String> headers,
            Control control) throws IOException {
        try (HttpTransport.Response response =
                     HttpTransport.open(source, source, headers, "bytes=0-0", null, control)) {
            requireIdentityEncoding(response);
            String filename = DownloadFileNames.filename(
                    response.header("Content-Disposition"), response.uri());
            String mime = DownloadFileNames.mime(response.header("Content-Type"), filename);
            String etag = strongEtag(response.header("ETag"));
            String lastModified = nonBlank(response.header("Last-Modified"));

            if (response.status() == 206) {
                ContentRange range = parseContentRange(response.header("Content-Range"));
                if (range != null && range.start == 0 && range.end == 0 && range.total > 0) {
                    return new Inspection(
                            response.uri(), range.total, true, etag, lastModified, filename, mime);
                }
                return new Inspection(
                        response.uri(), responseLength(response), false, etag, lastModified,
                        filename, mime);
            }
            if (response.status() == 200) {
                return new Inspection(
                        response.uri(), responseLength(response), false, etag, lastModified,
                        filename, mime);
            }
            if (response.status() == 416) {
                String contentRange = response.header("Content-Range");
                long total = -1;
                if (contentRange != null) {
                    Matcher unsatisfied = UNSATISFIED_RANGE.matcher(contentRange);
                    if (unsatisfied.matches()) {
                        total = parseNonNegativeLong(unsatisfied.group(1));
                    }
                }
                return new Inspection(
                        response.uri(), total, false, etag, lastModified, filename, mime);
            }
            throw httpStatus(response.status());
        }
    }

    private static Result downloadSingle(
            URI source,
            Map<String, String> headers,
            File taskDir,
            String resourceKey,
            Inspection inspection,
            Control control,
            Progress progress) throws IOException {
        Meta existing = loadMeta(taskDir);
        File complete = new File(taskDir, COMPLETE_NAME);
        boolean hasValidator = inspection.validator() != null;
        if (hasValidator
                && compatible(existing, resourceKey, inspection, false)
                && complete.isFile()
                && (inspection.total < 0 || complete.length() == inspection.total)) {
            return result(complete, existing.filename, existing.mime);
        }
        if (!compatible(existing, resourceKey, inspection, false)) {
            clean(taskDir);
        } else if (!hasValidator) {
            delete(complete);
        }

        Meta meta = Meta.single(resourceKey, inspection);
        saveMeta(taskDir, meta);
        checkSpace(taskDir, inspection.total < 0 ? 0 : inspection.total);
        File part = new File(taskDir, SINGLE_PART_NAME);
        IOException lastFailure = null;

        for (int attempt = 0; attempt < SINGLE_ATTEMPTS; attempt++) {
            control.check();
            delete(part);
            ProgressTracker tracker = new ProgressTracker(
                    inspection.total, new long[]{0}, progress);
            try (HttpTransport.Response response =
                         HttpTransport.open(source, source, headers, null, null, control)) {
                if (response.status() != 200) {
                    DownloadException failure = httpStatus(response.status());
                    if (retryable(failure) && attempt + 1 < SINGLE_ATTEMPTS) {
                        lastFailure = failure;
                        pause(control, 350L * (attempt + 1));
                        continue;
                    }
                    throw failure;
                }
                if (!inspection.finalUriHash.equals(finalUriHash(response.uri()))) {
                    throw new DownloadException(
                            DownloadException.Code.RESOURCE_CHANGED,
                            "final URI changed");
                }
                requireIdentityEncoding(response);
                long responseTotal = responseLength(response);
                if (inspection.total >= 0 && responseTotal >= 0
                        && inspection.total != responseTotal) {
                    throw new DownloadException(
                            DownloadException.Code.RESOURCE_CHANGED,
                            "content length changed");
                }
                String filename = DownloadFileNames.filename(
                        response.header("Content-Disposition"), response.uri());
                String mime = DownloadFileNames.mime(response.header("Content-Type"), filename);
                meta = Meta.single(resourceKey, new Inspection(
                        response.uri(), responseTotal, false,
                        strongEtag(response.header("ETag")),
                        nonBlank(response.header("Last-Modified")), filename, mime));
                saveMeta(taskDir, meta);

                InputStream input = response.body();
                if (input == null) {
                    throw new DownloadException(
                            DownloadException.Code.MALFORMED_RESPONSE, "missing response body");
                }
                try (FileOutputStream output = new FileOutputStream(part, false)) {
                    copySingle(input, output, responseTotal, control, tracker);
                    output.getFD().sync();
                }
                long actual = part.length();
                if (responseTotal >= 0 && actual != responseTotal) {
                    throw new DownloadException(
                            DownloadException.Code.SIZE_MISMATCH, "single response size mismatch");
                }
                moveReplace(part, complete);
                delete(new File(taskDir, STATE_NAME));
                return new Result(complete, filename, mime, actual);
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                if (e instanceof DownloadException
                        && ((DownloadException) e).code()
                        == DownloadException.Code.RESOURCE_CHANGED) {
                    throw e;
                }
                lastFailure = mapStorageFailure(e);
                if (!retryable(lastFailure) || attempt + 1 >= SINGLE_ATTEMPTS) {
                    throw lastFailure;
                }
                pause(control, 350L * (attempt + 1));
            }
        }
        throw lastFailure == null
                ? new DownloadException(DownloadException.Code.NETWORK, "single download failed")
                : lastFailure;
    }

    private static Result downloadSegmented(
            URI source,
            Map<String, String> headers,
            File taskDir,
            String resourceKey,
            Inspection inspection,
            Control control,
            Progress progress) throws IOException {
        Meta meta = loadMeta(taskDir);
        boolean compatible = compatible(meta, resourceKey, inspection, true);
        File complete = new File(taskDir, COMPLETE_NAME);
        if (compatible && complete.isFile() && complete.length() == inspection.total) {
            return result(complete, meta.filename, meta.mime);
        }
        if (!compatible) {
            clean(taskDir);
        }

        long segmentSize = inspection.segmentSize(inspection.total);
        int segmentCount = (int) ((inspection.total - 1) / segmentSize + 1);
        meta = Meta.segmented(resourceKey, inspection, segmentSize, segmentCount);
        File part = new File(taskDir, COMPLETE_PART_NAME);
        File stateFile = new File(taskDir, STATE_NAME);
        long[] expected = new long[segmentCount];
        long[] completed = new long[segmentCount];
        for (int i = 0; i < segmentCount; i++) {
            long start = i * segmentSize;
            expected[i] = Math.min(segmentSize, inspection.total - start);
        }

        boolean partValid = part.isFile() && part.length() == inspection.total;
        if (partValid && !loadState(stateFile, completed, expected)) {
            Arrays.fill(completed, 0L);
            delete(stateFile);
        } else if (!partValid) {
            delete(part);
            delete(stateFile);
        }

        long remaining = 0;
        for (int i = 0; i < segmentCount; i++) {
            remaining += expected[i] - completed[i];
        }
        checkSpace(taskDir, remaining);
        if (!partValid) {
            try (RandomAccessFile file = new RandomAccessFile(part, "rw")) {
                file.setLength(inspection.total);
            } catch (IOException e) {
                throw mapStorageFailure(e);
            }
        }
        saveMeta(taskDir, meta);
        saveState(stateFile, completed);

        ProgressTracker tracker = new ProgressTracker(inspection.total, completed, progress);
        SegmentStore store = new SegmentStore(stateFile, completed, expected, tracker);
        runSegments(
                source, headers, part, inspection, store, control);
        control.check();

        for (int i = 0; i < segmentCount; i++) {
            if (store.get(i) != expected[i]) {
                throw new DownloadException(
                        DownloadException.Code.SIZE_MISMATCH, "segment size mismatch");
            }
        }
        if (part.length() != inspection.total) {
            throw new DownloadException(
                    DownloadException.Code.SIZE_MISMATCH, "complete part size mismatch");
        }
        try (RandomAccessFile file = new RandomAccessFile(part, "rw")) {
            file.getFD().sync();
        } catch (IOException e) {
            throw mapStorageFailure(e);
        }
        moveReplace(part, complete);
        delete(stateFile);
        tracker.force(inspection.total);
        return new Result(complete, meta.filename, meta.mime, inspection.total);
    }

    private static void runSegments(
            URI source,
            Map<String, String> headers,
            File part,
            Inspection inspection,
            SegmentStore store,
            Control externalControl) throws IOException {
        Control localControl = new Control(externalControl.publicOnly);
        Runnable bridge = localControl::stop;
        externalControl.addStopListener(bridge);
        ExecutorService executor = Executors.newFixedThreadPool(
                store.count(), new SegmentThreadFactory());
        List<Future<?>> futures = new ArrayList<>();
        AtomicReference<IOException> terminalFailure = new AtomicReference<>();
        try {
            long segmentSize = inspection.segmentSize(inspection.total);
            for (int index = 0; index < store.count(); index++) {
                final int segment = index;
                futures.add(executor.submit((Callable<Void>) () -> {
                    try {
                        downloadSegment(
                                source, headers, part, inspection, segmentSize,
                                segment, store, localControl);
                        return null;
                    } catch (IOException | RuntimeException e) {
                        IOException failure = e instanceof IOException
                                ? (IOException) e
                                : new DownloadException(
                                        DownloadException.Code.NETWORK,
                                        "segment worker failed", e);
                        if (!(failure instanceof InterruptedIOException)) {
                            terminalFailure.compareAndSet(null, failure);
                        }
                        localControl.stop();
                        throw e;
                    }
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException ignored) {
                    // The worker records its terminal failure before stopping peers.
                } catch (InterruptedException e) {
                    localControl.stop();
                    Thread.currentThread().interrupt();
                    InterruptedIOException interrupted =
                            new InterruptedIOException("download interrupted");
                    interrupted.initCause(e);
                    throw interrupted;
                }
            }
            externalControl.check();
            IOException rootFailure = terminalFailure.get();
            if (rootFailure != null) {
                throw rootFailure;
            }
        } finally {
            localControl.stop();
            externalControl.removeStopListener(bridge);
            executor.shutdownNow();
        }
    }

    private static void downloadSegment(
            URI source,
            Map<String, String> headers,
            File part,
            Inspection inspection,
            long segmentSize,
            int index,
            SegmentStore store,
            Control control) throws IOException {
        long expected = store.expected(index);
        long absoluteStart = index * segmentSize;
        IOException lastFailure = null;

        for (int attempt = 0; attempt < SEGMENT_ATTEMPTS; attempt++) {
            control.check();
            long completed = store.get(index);
            if (completed == expected) {
                return;
            }
            if (completed < 0 || completed > expected) {
                throw new DownloadException(
                        DownloadException.Code.SIZE_MISMATCH, "invalid segment state");
            }
            long first = absoluteStart + completed;
            long last = absoluteStart + expected - 1;
            String range = "bytes=" + first + "-" + last;
            try (RandomAccessFile output = new RandomAccessFile(part, "rw")) {
                if (output.length() != inspection.total) {
                    throw new DownloadException(
                            DownloadException.Code.SIZE_MISMATCH, "part file length changed");
                }
                output.seek(first);
                try (HttpTransport.Response response = HttpTransport.open(
                        source, source, headers, range, inspection.validator(), control)) {
                    if (response.status() >= 500) {
                        throw httpStatus(response.status());
                    }
                    if (!inspection.finalUriHash.equals(finalUriHash(response.uri()))) {
                        throw new DownloadException(
                                DownloadException.Code.RESOURCE_CHANGED,
                                "segment final URI changed");
                    }
                    if (response.status() == 200 || response.status() == 416) {
                        throw new DownloadException(
                                DownloadException.Code.RANGE_UNAVAILABLE,
                                "server no longer provides the requested range");
                    }
                    if (response.status() == 412) {
                        throw new DownloadException(
                                DownloadException.Code.RESOURCE_CHANGED,
                                "server no longer honors range validator");
                    }
                    if (response.status() != 206) {
                        throw httpStatus(response.status());
                    }
                    ContentRange contentRange =
                            parseContentRange(response.header("Content-Range"));
                    if (contentRange == null
                            || contentRange.start != first
                            || contentRange.end != last
                            || contentRange.total != inspection.total) {
                        throw new DownloadException(
                                DownloadException.Code.RESOURCE_CHANGED,
                                "content range changed");
                    }
                    if (!validatorStillMatches(response, inspection)) {
                        throw new DownloadException(
                                DownloadException.Code.RESOURCE_CHANGED,
                                "resource validator changed");
                    }
                    requireIdentityEncoding(response);
                    long expectedBody = expected - completed;
                    long declared = responseLength(response);
                    if (declared >= 0 && declared != expectedBody) {
                        throw new DownloadException(
                                DownloadException.Code.MALFORMED_RESPONSE,
                                "range content length mismatch");
                    }
                    InputStream input = response.body();
                    if (input == null) {
                        throw new DownloadException(
                                DownloadException.Code.MALFORMED_RESPONSE,
                                "missing range response body");
                    }
                    long checkpoint = completed;
                    byte[] buffer = new byte[BUFFER_BYTES];
                    boolean allowCheckpoint = true;
                    try {
                        while (completed < expected) {
                            control.check();
                            int read = input.read(
                                    buffer, 0, (int) Math.min(buffer.length, expected - completed));
                            if (read < 0) {
                                throw new IOException("range response ended early");
                            }
                            if (read == 0) {
                                continue;
                            }
                            output.write(buffer, 0, read);
                            completed += read;
                            store.progress(index, completed);
                            if (completed < expected
                                    && completed - checkpoint >= CHECKPOINT_BYTES) {
                                output.getFD().sync();
                                store.record(index, completed);
                                checkpoint = completed;
                            }
                        }
                        if (declared < 0) {
                            int extra;
                            do {
                                control.check();
                                extra = input.read();
                            } while (extra == 0);
                            if (extra >= 0) {
                                allowCheckpoint = false;
                                throw new DownloadException(
                                        DownloadException.Code.MALFORMED_RESPONSE,
                                        "range response exceeded requested length");
                            }
                        }
                        output.getFD().sync();
                        store.record(index, completed);
                        return;
                    } catch (IOException e) {
                        if (allowCheckpoint) {
                            try {
                                output.getFD().sync();
                                store.record(index, completed);
                            } catch (IOException ignored) {
                                // Preserve the original transfer failure.
                            }
                        }
                        throw e;
                    }
                }
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                control.check();
                lastFailure = mapStorageFailure(e);
                if (!retryable(lastFailure) || attempt + 1 >= SEGMENT_ATTEMPTS) {
                    throw lastFailure;
                }
                pause(control, 350L * (attempt + 1));
            }
        }
        throw lastFailure == null
                ? new DownloadException(DownloadException.Code.NETWORK, "segment failed")
                : lastFailure;
    }

    private static void copySingle(
            InputStream input,
            FileOutputStream output,
            long expected,
            Control control,
            ProgressTracker tracker) throws IOException {
        byte[] buffer = new byte[BUFFER_BYTES];
        long copied = 0;
        while (true) {
            control.check();
            int read = input.read(buffer);
            if (read < 0) {
                break;
            }
            if (read == 0) {
                continue;
            }
            if (expected >= 0 && copied + read > expected) {
                throw new DownloadException(
                        DownloadException.Code.SIZE_MISMATCH, "response exceeded content length");
            }
            output.write(buffer, 0, read);
            copied += read;
            tracker.progress(0, copied);
        }
        if (expected >= 0 && copied != expected) {
            throw new IOException("response ended before content length");
        }
        tracker.force(copied);
    }

    private static boolean compatible(
            Meta meta, String resourceKey, Inspection inspection, boolean segmented) {
        return meta != null
                && meta.version == 2
                && resourceKey.equals(meta.resourceKey)
                && inspection.finalUriHash.equals(meta.finalUriHash)
                && (segmented ? "segmented".equals(meta.mode) : "single".equals(meta.mode))
                && meta.total == inspection.total
                && equal(meta.etag, inspection.etag)
                && equal(meta.lastModified, inspection.lastModified)
                && (!segmented
                || (meta.segmentCount >= 1
                && meta.segmentCount <= MAX_SEGMENTS
                && meta.segmentSize == inspection.segmentSize(inspection.total)));
    }

    private static Meta loadMeta(File taskDir) {
        File file = new File(taskDir, META_NAME);
        if (!file.isFile()) {
            return null;
        }
        Properties properties = new Properties();
        try (FileInputStream input = new FileInputStream(file)) {
            properties.load(input);
            return Meta.from(properties);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void saveMeta(File taskDir, Meta meta) throws IOException {
        File target = new File(taskDir, META_NAME);
        File temp = new File(taskDir, META_NAME + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temp, false)) {
            meta.toProperties().store(output, "Jian downloader state");
            output.getFD().sync();
        }
        moveReplace(temp, target);
    }

    private static boolean loadState(
            File file, long[] completed, long[] expected) {
        if (!file.isFile()) {
            return false;
        }
        Properties properties = new Properties();
        try (FileInputStream input = new FileInputStream(file)) {
            properties.load(input);
            if (!"1".equals(properties.getProperty("version"))
                    || !String.valueOf(expected.length).equals(properties.getProperty("count"))) {
                return false;
            }
            for (int i = 0; i < expected.length; i++) {
                long value = Long.parseLong(properties.getProperty("s" + i, "-1"));
                if (value < 0 || value > expected[i]) {
                    return false;
                }
                completed[i] = value;
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static void saveState(File file, long[] completed) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("version", "1");
        properties.setProperty("count", String.valueOf(completed.length));
        for (int i = 0; i < completed.length; i++) {
            properties.setProperty("s" + i, String.valueOf(completed[i]));
        }
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temp, false)) {
            properties.store(output, "Jian segment progress");
            output.getFD().sync();
        }
        moveReplace(temp, file);
    }

    private static void checkSpace(File taskDir, long required) throws DownloadException {
        if (required <= 0) {
            return;
        }
        long usable = taskDir.getUsableSpace();
        if (usable > 0 && (required > usable || usable - required < SPACE_SAFETY_BYTES)) {
            throw new DownloadException(
                    DownloadException.Code.OUT_OF_SPACE, "insufficient free space");
        }
    }

    private static String resourceKey(
            URI source, Map<String, String> headers, String finalUriHash)
            throws DownloadException {
        URI stable = withoutFragment(source);
        TreeMap<String, String> sorted =
                new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(headers);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new DownloadException(
                    DownloadException.Code.STORAGE, "SHA-256 unavailable", e);
        }
        updateDigest(digest, stable.toASCIIString());
        updateDigest(digest, finalUriHash);
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            updateDigest(digest, entry.getKey());
            updateDigest(digest, entry.getValue());
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest.digest()) {
            hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        }
        return hex.toString();
    }

    private static void updateDigest(MessageDigest digest, String value) {
        if (value == null) {
            value = "";
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (bytes.length >>> 24));
        digest.update((byte) (bytes.length >>> 16));
        digest.update((byte) (bytes.length >>> 8));
        digest.update((byte) bytes.length);
        digest.update(bytes);
    }

    static URI withoutFragment(URI source) throws DownloadException {
        try {
            String text = source.toString();
            int fragment = text.indexOf('#');
            return URI.create(fragment < 0 ? text : text.substring(0, fragment));
        } catch (IllegalArgumentException e) {
            throw new DownloadException(
                    DownloadException.Code.INVALID_SOURCE, "invalid source", e);
        }
    }

    static String finalUriHash(URI uri) throws DownloadException {
        return sha256Hex(normalizedFinalUri(uri));
    }

    static String normalizedFinalUri(URI uri) throws DownloadException {
        URI normalized = withoutFragment(uri).normalize();
        String scheme = normalized.getScheme().toLowerCase(java.util.Locale.ROOT);
        String host = normalized.getHost().toLowerCase(java.util.Locale.ROOT);
        if (host.indexOf(':') >= 0 && !host.startsWith("[")) {
            host = "[" + host + "]";
        }
        int port = normalized.getPort();
        int defaultPort = "https".equals(scheme) ? 443 : 80;
        String path = normalized.getRawPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        StringBuilder identity = new StringBuilder();
        identity.append(scheme).append("://").append(host);
        if (port != -1 && port != defaultPort) {
            identity.append(':').append(port);
        }
        identity.append(path);
        if (normalized.getRawQuery() != null) {
            identity.append('?').append(normalized.getRawQuery());
        }
        return identity.toString();
    }

    private static String sha256Hex(String value) throws DownloadException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new DownloadException(
                    DownloadException.Code.STORAGE, "SHA-256 unavailable", e);
        }
        updateDigest(digest, value);
        StringBuilder hex = new StringBuilder(64);
        for (byte item : digest.digest()) {
            hex.append(String.format(java.util.Locale.ROOT, "%02x", item & 0xff));
        }
        return hex.toString();
    }

    private static void ensureDirectory(File directory) throws DownloadException {
        if (directory.isDirectory()) {
            return;
        }
        if (!directory.mkdirs() && !directory.isDirectory()) {
            throw new DownloadException(
                    DownloadException.Code.STORAGE, "cannot create task directory");
        }
    }

    private static Result result(File file, String filename, String mime) {
        String safeFilename = DownloadFileNames.sanitize(filename);
        String safeMime = DownloadFileNames.mime(mime, safeFilename);
        return new Result(file, safeFilename, safeMime, file.length());
    }

    private static ContentRange parseContentRange(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = CONTENT_RANGE.matcher(value);
        if (!matcher.matches()) {
            return null;
        }
        long start = parseNonNegativeLong(matcher.group(1));
        long end = parseNonNegativeLong(matcher.group(2));
        long total = parseNonNegativeLong(matcher.group(3));
        if (start < 0 || end < start || total < 0) {
            return null;
        }
        return new ContentRange(start, end, total);
    }

    private static long parseNonNegativeLong(String value) {
        try {
            long parsed = Long.parseLong(value);
            return parsed < 0 ? -1 : parsed;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long responseLength(HttpTransport.Response response) {
        String value = response.header("Content-Length");
        return value == null ? -1 : parseNonNegativeLong(value.trim());
    }

    private static void requireIdentityEncoding(HttpTransport.Response response)
            throws DownloadException {
        String encoding = response.header("Content-Encoding");
        if (encoding != null && !encoding.isBlank()
                && !"identity".equalsIgnoreCase(encoding.trim())) {
            throw new DownloadException(
                    DownloadException.Code.MALFORMED_RESPONSE,
                    "unexpected content encoding");
        }
    }

    private static boolean validatorStillMatches(
            HttpTransport.Response response, Inspection inspection) {
        String etag = strongEtag(response.header("ETag"));
        String lastModified = nonBlank(response.header("Last-Modified"));
        if (inspection.etag != null) {
            return equal(etag, inspection.etag)
                    && (lastModified == null || equal(lastModified, inspection.lastModified));
        }
        return inspection.lastModified != null
                && equal(lastModified, inspection.lastModified);
    }

    private static String strongEtag(String value) {
        String trimmed = nonBlank(value);
        if (trimmed == null || trimmed.startsWith("W/") || trimmed.startsWith("w/")) {
            return null;
        }
        return trimmed;
    }

    private static String nonBlank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static boolean equal(String first, String second) {
        return first == null ? second == null : first.equals(second);
    }

    private static DownloadException httpStatus(int status) {
        return new DownloadException(
                DownloadException.Code.HTTP_STATUS, "HTTP status " + status);
    }

    private static boolean retryable(IOException failure) {
        if (failure instanceof InterruptedIOException) {
            return false;
        }
        if (failure instanceof DownloadException) {
            DownloadException download = (DownloadException) failure;
            if (download.code() == DownloadException.Code.NETWORK) {
                return true;
            }
            return download.code() == DownloadException.Code.HTTP_STATUS
                    && download.getMessage() != null
                    && download.getMessage().matches(".*HTTP status 5\\d\\d$");
        }
        return true;
    }

    private static IOException mapStorageFailure(IOException failure) {
        String message = failure.getMessage();
        if (message != null
                && (message.contains("ENOSPC")
                || message.toLowerCase(java.util.Locale.ROOT).contains("no space left"))) {
            return new DownloadException(
                    DownloadException.Code.OUT_OF_SPACE, "insufficient free space", failure);
        }
        return failure;
    }

    private static void pause(Control control, long millis) throws InterruptedIOException {
        long remaining = millis;
        while (remaining > 0) {
            control.check();
            long step = Math.min(remaining, 100L);
            try {
                Thread.sleep(step);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                InterruptedIOException interrupted =
                        new InterruptedIOException("download interrupted");
                interrupted.initCause(e);
                throw interrupted;
            }
            remaining -= step;
        }
        control.check();
    }

    private static void moveReplace(File source, File target) throws IOException {
        try {
            Files.move(
                    source.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException first) {
            try {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException second) {
                second.addSuppressed(first);
                throw new DownloadException(
                        DownloadException.Code.STORAGE, "cannot finalize download file", second);
            }
        }
    }

    private static void delete(File file) throws IOException {
        if (file.exists() && !file.delete() && file.exists()) {
            throw new DownloadException(
                    DownloadException.Code.STORAGE, "cannot remove download state");
        }
    }

    public static final class Control {
        final boolean publicOnly;
        public Control() { this(false); }
        public Control(boolean publicOnly) { this.publicOnly = publicOnly; }
        private final AtomicBoolean stopped = new AtomicBoolean();
        private final Set<Closeable> closeables = ConcurrentHashMap.newKeySet();
        private final Set<Runnable> stopListeners = ConcurrentHashMap.newKeySet();

        public void stop() {
            if (stopped.compareAndSet(false, true)) {
                for (Runnable listener : stopListeners) {
                    try {
                        listener.run();
                    } catch (RuntimeException ignored) {
                        // One listener must not prevent the remaining cleanup.
                    }
                }
                for (Closeable closeable : closeables) {
                    try {
                        closeable.close();
                    } catch (IOException ignored) {
                        // Stopping is best effort; check() reports cancellation.
                    }
                }
                closeables.clear();
            }
        }

        public void check() throws InterruptedIOException {
            if (stopped.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("download stopped");
            }
        }

        public boolean isStopped() {
            return stopped.get();
        }

        void addCloseable(Closeable closeable) {
            closeables.add(closeable);
            if (stopped.get() && closeables.remove(closeable)) {
                try {
                    closeable.close();
                } catch (IOException ignored) {
                    // check() reports the stopped state.
                }
            }
        }

        void removeCloseable(Closeable closeable) {
            closeables.remove(closeable);
        }

        void addStopListener(Runnable listener) {
            if (stopped.get()) {
                listener.run();
                return;
            }
            stopListeners.add(listener);
            if (stopped.get() && stopListeners.remove(listener)) {
                listener.run();
            }
        }

        void removeStopListener(Runnable listener) {
            stopListeners.remove(listener);
        }
    }

    @FunctionalInterface
    public interface Progress {
        void onProgress(long downloaded, long total);
    }

    public static final class Result {
        public final File file;
        public final String filename;
        public final String mime;
        public final long bytes;

        private Result(File file, String filename, String mime, long bytes) {
            this.file = file;
            this.filename = filename;
            this.mime = mime;
            this.bytes = bytes;
        }

        public File file() {
            return file;
        }

        public String filename() {
            return filename;
        }

        public String mime() {
            return mime;
        }

        public long bytes() {
            return bytes;
        }
    }

    private static final class ProgressTracker {
        private final AtomicLongArray values;
        private final long total;
        private final Progress callback;
        private long lastReport;

        private ProgressTracker(long total, long[] initial, Progress callback) {
            this.total = total;
            this.values = new AtomicLongArray(initial);
            this.callback = callback;
        }

        private void progress(int index, long value) {
            values.set(index, value);
            synchronized (this) {
                long now = System.currentTimeMillis();
                if (now - lastReport < 200) {
                    return;
                }
                lastReport = now;
                notifyProgress(sum(), total);
            }
        }

        private synchronized void force(long value) {
            if (values.length() == 1) {
                values.set(0, value);
            }
            notifyProgress(sum(), total);
        }

        private void notifyProgress(long downloaded, long total) {
            try {
                callback.onProgress(downloaded, total);
            } catch (RuntimeException ignored) {
                // A UI callback must not corrupt durable transfer state.
            }
        }

        private long sum() {
            long result = 0;
            for (int i = 0; i < values.length(); i++) {
                result += values.get(i);
            }
            return result;
        }
    }

    private static final class SegmentStore {
        private final File stateFile;
        private final long[] completed;
        private final long[] expected;
        private final ProgressTracker tracker;

        private SegmentStore(
                File stateFile,
                long[] completed,
                long[] expected,
                ProgressTracker tracker) {
            this.stateFile = stateFile;
            this.completed = completed;
            this.expected = expected;
            this.tracker = tracker;
        }

        private int count() {
            return completed.length;
        }

        private synchronized long get(int index) {
            return completed[index];
        }

        private long expected(int index) {
            return expected[index];
        }

        private void progress(int index, long value) {
            tracker.progress(index, value);
        }

        private synchronized void record(int index, long value) throws IOException {
            completed[index] = value;
            saveState(stateFile, completed);
            tracker.progress(index, value);
        }
    }

    private static final class Inspection {
        private final URI finalUri;
        private final String finalUriHash;
        private final long total;
        private final boolean rangeCapable;
        private final String etag;
        private final String lastModified;
        private final String filename;
        private final String mime;

        private Inspection(
                URI finalUri,
                long total,
                boolean rangeCapable,
                String etag,
                String lastModified,
                String filename,
                String mime) throws DownloadException {
            this(
                    finalUri, DownloadEngine.finalUriHash(finalUri), total, rangeCapable,
                    etag, lastModified, filename, mime);
        }

        private Inspection(
                URI finalUri,
                String finalUriHash,
                long total,
                boolean rangeCapable,
                String etag,
                String lastModified,
                String filename,
                String mime) {
            this.finalUri = finalUri;
            this.finalUriHash = finalUriHash;
            this.total = total;
            this.rangeCapable = rangeCapable;
            this.etag = etag;
            this.lastModified = lastModified;
            this.filename = filename;
            this.mime = mime;
        }

        private String validator() {
            return etag != null ? etag : lastModified;
        }

        private boolean resumable() {
            return rangeCapable && total > 0 && validator() != null;
        }

        private Inspection asSingle() {
            return new Inspection(
                    finalUri, finalUriHash, total, false, etag, lastModified, filename, mime);
        }

        private long segmentSize(long size) {
            if (size < MIN_SEGMENTED_BYTES) {
                return size;
            }
            return size / MAX_SEGMENTS + (size % MAX_SEGMENTS == 0 ? 0 : 1);
        }
    }

    private static final class ContentRange {
        private final long start;
        private final long end;
        private final long total;

        private ContentRange(long start, long end, long total) {
            this.start = start;
            this.end = end;
            this.total = total;
        }
    }

    private static final class Meta {
        private final int version;
        private final String resourceKey;
        private final String finalUriHash;
        private final String mode;
        private final long total;
        private final String etag;
        private final String lastModified;
        private final String filename;
        private final String mime;
        private final long segmentSize;
        private final int segmentCount;

        private Meta(
                int version,
                String resourceKey,
                String finalUriHash,
                String mode,
                long total,
                String etag,
                String lastModified,
                String filename,
                String mime,
                long segmentSize,
                int segmentCount) {
            this.version = version;
            this.resourceKey = resourceKey;
            this.finalUriHash = finalUriHash;
            this.mode = mode;
            this.total = total;
            this.etag = etag;
            this.lastModified = lastModified;
            this.filename = filename;
            this.mime = mime;
            this.segmentSize = segmentSize;
            this.segmentCount = segmentCount;
        }

        private static Meta single(String key, Inspection inspection) {
            return new Meta(
                    2, key, inspection.finalUriHash, "single",
                    inspection.total, inspection.etag,
                    inspection.lastModified, inspection.filename, inspection.mime, 0, 0);
        }

        private static Meta segmented(
                String key, Inspection inspection, long segmentSize, int segmentCount) {
            return new Meta(
                    2, key, inspection.finalUriHash, "segmented",
                    inspection.total, inspection.etag,
                    inspection.lastModified, inspection.filename, inspection.mime,
                    segmentSize, segmentCount);
        }

        private static Meta from(Properties properties) {
            return new Meta(
                    Integer.parseInt(properties.getProperty("version", "-1")),
                    properties.getProperty("resourceKey", ""),
                    properties.getProperty("finalUriHash", ""),
                    properties.getProperty("mode", ""),
                    Long.parseLong(properties.getProperty("total", "-1")),
                    blankToNull(properties.getProperty("etag")),
                    blankToNull(properties.getProperty("lastModified")),
                    DownloadFileNames.sanitize(properties.getProperty("filename")),
                    DownloadFileNames.mime(properties.getProperty("mime"), null),
                    Long.parseLong(properties.getProperty("segmentSize", "0")),
                    Integer.parseInt(properties.getProperty("segmentCount", "0")));
        }

        private Properties toProperties() {
            Properties properties = new Properties();
            properties.setProperty("version", String.valueOf(version));
            properties.setProperty("resourceKey", resourceKey);
            properties.setProperty("finalUriHash", finalUriHash);
            properties.setProperty("mode", mode);
            properties.setProperty("total", String.valueOf(total));
            if (etag != null) {
                properties.setProperty("etag", etag);
            }
            if (lastModified != null) {
                properties.setProperty("lastModified", lastModified);
            }
            properties.setProperty("filename", filename);
            properties.setProperty("mime", mime);
            properties.setProperty("segmentSize", String.valueOf(segmentSize));
            properties.setProperty("segmentCount", String.valueOf(segmentCount));
            return properties;
        }

        private static String blankToNull(String value) {
            return value == null || value.isBlank() ? null : value;
        }
    }

    private static final class SegmentThreadFactory implements ThreadFactory {
        private int next;

        @Override
        public synchronized Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "jian-download-segment-" + (++next));
            thread.setDaemon(true);
            return thread;
        }
    }
}
