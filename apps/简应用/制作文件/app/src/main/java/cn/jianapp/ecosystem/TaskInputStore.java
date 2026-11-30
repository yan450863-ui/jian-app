package cn.jianapp.ecosystem;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;

import cn.jianapp.contract.Request;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Private, bounded staging for content URI inputs.
 *
 * The caller supplies the task UUID only after the dispatcher has accepted the task.
 * The caller's background executor invokes {@link #prepare(String, Request)}
 * synchronously; only potentially blocking input close runs on daemon workers.
 */
public final class TaskInputStore {
    public static final String AUTHORITY = "cn.jianapp.offline.ecosystem.inputs";
    public static final long MAX_TASK_BYTES = 512L * 1024L * 1024L;
    public static final long MAX_TOTAL_BYTES = 1024L * 1024L * 1024L;
    private static final String INPUT = "input.bin";
    private static final String STAGE = "input.bin.stage";
    private static final String META = "meta.json";
    private static final String META_STAGE = "meta.json.stage";
    private static final int MAX_META_BYTES = 4 * 1024;
    private static final String FALLBACK_NAME = "input";
    private static final String FALLBACK_MIME = "application/octet-stream";
    private static final int COPY_BUFFER = 64 * 1024;
    private static final String UUID_PATTERN =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    /** Serializes copies and quota accounting. Release and provider reads never wait for this. */
    private static final ReentrantLock COPY_LOCK = new ReentrantLock();
    /** Protects only short final-file, metadata and provider filesystem operations. */
    static final Object FILE_LOCK = new Object();
    /** Input close must never run on the thread calling {@link CopyControl#cancel()}. */
    private static final ExecutorService INPUT_CLOSERS = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "ecosystem-input-close");
        thread.setDaemon(true);
        return thread;
    });

    private final File root;
    private final ContentResolver resolver;

    public TaskInputStore(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required");
        Context application = context.getApplicationContext();
        if (application == null) throw new IllegalArgumentException("Application context is required");
        this.resolver = application.getContentResolver();
        try {
            // Android may expose /data/user/0 through a platform-owned parent alias.
            // Canonicalize that trusted base, then reject links inside our own subtree.
            File rawRoot = new File(application.getNoBackupFilesDir().getCanonicalFile(), "ecosystem-inputs-v1")
                    .getAbsoluteFile();
            File canonicalRoot = rawRoot.getCanonicalFile();
            if (!canonicalRoot.equals(rawRoot)) {
                throw new IllegalStateException("Input root must not be a symbolic link");
            }
            root = canonicalRoot;
        } catch (IOException failure) {
            throw new IllegalStateException("Input staging root unavailable", failure);
        }
        ensureRoot();
    }

    /**
     * Copies a content input into private task storage and returns a Request whose
     * input is the provider URI. Non-content inputs are returned unchanged.
     *
     * SecurityException from the source provider is deliberately not wrapped.
     */
    public Request prepare(String taskId, Request request) throws IOException {
        return prepare(taskId, request, new CopyControl());
    }

    /**
     * Cancellable form of {@link #prepare(String, Request)}.
     *
     * The control may be cancelled from any thread. Cancellation is checked before
     * publishing final files while holding FILE_LOCK, so a cancelled copy cannot
     * republish after the host has cancelled it and released its task directory.
     */
    public Request prepare(String taskId, Request request, CopyControl control) throws IOException {
        if (request == null) throw new IllegalArgumentException("Request is required");
        if (control == null) throw new IllegalArgumentException("CopyControl is required");
        control.checkCancelled();
        String input = request.input;
        if (input == null || !input.startsWith("content:")) return request;
        if (taskId == null) throw new IllegalArgumentException("Task id is required");
        requireTaskId(taskId);

        Uri source = parseContentUri(input);
        Metadata metadata = sourceMetadata(source, request.mimeType, control);
        byte[] metadataBytes = encodeMetadata(metadata);
        control.checkCancelled();
        acquireCopyLock(control);
        try {
            control.checkCancelled();
            File taskDir;
            File finalFile;
            File stageFile;
            File metaFile;
            File metaStage;
            long copyLimit;
            synchronized (FILE_LOCK) {
                control.checkCancelled();
                taskDir = safeTaskDirectory(taskId);
                ensureTaskDirectory(taskDir);
                finalFile = new File(taskDir, INPUT);
                stageFile = new File(taskDir, STAGE);
                metaFile = new File(taskDir, META);
                metaStage = new File(taskDir, META_STAGE);
                validateTaskEntries(taskDir);
                removeStaleStage(stageFile);
                removeStaleStage(metaStage);

                long retainedBytes = existingPayloadBytes(taskDir, finalFile)
                        + existingMetadataBytes(taskDir, metaFile);
                long otherBytes = payloadBytesExcluding(taskId);
                if (otherBytes < 0 || retainedBytes > MAX_TOTAL_BYTES
                        || otherBytes > MAX_TOTAL_BYTES - retainedBytes) {
                    throw new InputLimitException("Input storage quota exceeded");
                }
                long taskAllowance = MAX_TASK_BYTES - metadataBytes.length;
                long totalAllowance = MAX_TOTAL_BYTES - otherBytes - retainedBytes
                        - metadataBytes.length;
                copyLimit = Math.min(taskAllowance, totalAllowance);
                if (copyLimit < 0) throw new InputLimitException("Input storage quota exceeded");
            }

            try {
                copyBounded(source, stageFile, copyLimit, control);
                control.checkCancelled();
                writeMetadataStage(metaStage, metadataBytes);
                control.checkCancelled();
                synchronized (FILE_LOCK) {
                    control.checkCancelled();
                    if (!taskDir.isDirectory()) {
                        throw new IOException("Task input directory was released");
                    }
                    // Publish metadata first. input.bin is the visibility commit marker.
                    moveStageToFinal(metaStage, metaFile);
                    control.checkCancelled();
                    moveStageToFinal(stageFile, finalFile);
                    control.checkCancelled();
                }
            } catch (SecurityException denied) {
                cleanupStages(stageFile, metaStage);
                throw denied;
            } catch (IOException failure) {
                cleanupStages(stageFile, metaStage);
                throw failure;
            } catch (RuntimeException failure) {
                cleanupStages(stageFile, metaStage);
                throw failure;
            }

            control.checkCancelled();
            Uri output = new Uri.Builder()
                    .scheme("content")
                    .authority(AUTHORITY)
                    .appendPath(taskId)
                    .build();
            return new Request(request.protocolMin, request.protocolMax, request.requestId,
                    request.method, request.capabilityId, request.taskId, output.toString(),
                    request.mimeType, request.parameters);
        } finally {
            COPY_LOCK.unlock();
        }
    }

    private static void acquireCopyLock(CopyControl control) throws InterruptedIOException {
        while (true) {
            control.checkCancelled();
            try {
                if (COPY_LOCK.tryLock(100L, TimeUnit.MILLISECONDS)) return;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                InterruptedIOException stopped =
                        new InterruptedIOException("Interrupted while waiting for input copy slot");
                stopped.initCause(interrupted);
                throw stopped;
            }
        }
    }

    /**
     * Startup-only recovery. The caller must supply every durable task id before
     * normal task execution begins.
     *
     * A known task containing a stage file is an interrupted copy and is removed.
     * A task directory with no durable task record is orphaned and is removed.
     * Completed input.bin for a known task is retained. Unexpected entries fail
     * closed and are never traversed or deleted.
     */
    public Set<String> recoverInterrupted(Set<String> knownTaskIds) throws IOException {
        return recoverInterrupted(knownTaskIds, id -> {});
    }

    /** Persist the recovery decision before deletion; a failed commit must leave stage evidence. */
    public Set<String> recoverInterrupted(Set<String> knownTaskIds,
                                          java.util.function.Consumer<String> beforeDelete) throws IOException {
        if (beforeDelete == null) throw new IllegalArgumentException("Recovery callback required");
        if (knownTaskIds == null) {
            throw new IllegalArgumentException("Known task ids are required");
        }
        Set<String> known = new HashSet<>();
        for (String id : knownTaskIds) {
            requireTaskId(id);
            known.add(id);
        }

        COPY_LOCK.lock();
        try {
            synchronized (FILE_LOCK) {
                File[] children = root.listFiles();
                if (children == null) throw new IOException("Input root unreadable");
                java.util.List<RecoveryEntry> entries = new java.util.ArrayList<>(children.length);
                for (File child : children) {
                    String name = child.getName();
                    if (!name.matches(UUID_PATTERN)) {
                        throw new IOException("Invalid input root entry");
                    }
                    File taskDir;
                    try {
                        taskDir = safeTaskDirectory(name);
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException("Invalid input task entry", invalid);
                    }
                    if (!taskDir.equals(child.getAbsoluteFile()) || !taskDir.isDirectory()) {
                        throw new IOException("Invalid input task entry");
                    }
                    File[] files = validateTaskFiles(taskDir);
                    boolean interrupted = false;
                    for (File file : files) {
                        if (STAGE.equals(file.getName()) || META_STAGE.equals(file.getName())) {
                            interrupted = true;
                            break;
                        }
                    }
                    entries.add(new RecoveryEntry(name, taskDir, files, interrupted));
                }

                Set<String> recovered = new LinkedHashSet<>();
                for (RecoveryEntry entry : entries) {
                    if (entry.interrupted || !known.contains(entry.taskId)) {
                        if (entry.interrupted && known.contains(entry.taskId)) beforeDelete.accept(entry.taskId);
                        deleteTaskFiles(entry.directory, entry.files);
                        if (entry.interrupted) recovered.add(entry.taskId);
                    }
                }
                return recovered;
            }
        } finally {
            COPY_LOCK.unlock();
        }
    }

    /**
     * Removes only this UUID's own staged/final payload. Never waits for COPY_LOCK.
     * For an in-flight prepare, the caller must cancel its CopyControl first.
     */
    public void release(String taskId) throws IOException {
        synchronized (FILE_LOCK) {
            File taskDir = safeTaskDirectory(taskId);
            if (!taskDir.exists()) return;
            if (!taskDir.isDirectory()) throw new IOException("Task input path is not a directory");
            File[] files = validateTaskFiles(taskDir);
            deleteTaskFiles(taskDir, files);
        }
    }

    /** Returns the completed input.bin only; a stage file is never exposed. */
    public File resolve(String taskId) {
        synchronized (FILE_LOCK) {
            File taskDir;
            try {
                taskDir = safeTaskDirectory(taskId);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
            if (!taskDir.isDirectory()) return null;
            File file = new File(taskDir, INPUT);
            try {
                File canonical = file.getCanonicalFile();
                if (!canonical.equals(file.getAbsoluteFile())
                        || !canonical.getParentFile().equals(taskDir)
                        || !canonical.isFile()) return null;
                return canonical;
            } catch (IOException invalid) {
                return null;
            }
        }
    }

    /** Display name from metadata, with a safe legacy fallback. */
    public String displayName(String taskId) {
        synchronized (FILE_LOCK) {
            Metadata metadata = readMetadata(taskId);
            return metadata == null ? FALLBACK_NAME : metadata.displayName;
        }
    }

    /** MIME from metadata, with the provider's legacy fallback. */
    public String mimeType(String taskId) {
        synchronized (FILE_LOCK) {
            Metadata metadata = readMetadata(taskId);
            return metadata == null || metadata.mimeType.isEmpty()
                    ? FALLBACK_MIME : metadata.mimeType;
        }
    }

    private void ensureRoot() {
        if (root.exists()) {
            if (!root.isDirectory()) throw new IllegalStateException("Input root is not a directory");
            return;
        }
        if (!root.mkdirs() && !root.isDirectory()) {
            throw new IllegalStateException("Input root unavailable");
        }
    }

    private File safeTaskDirectory(String taskId) {
        requireTaskId(taskId);
        try {
            File raw = new File(root, taskId).getAbsoluteFile();
            File candidate = raw.getCanonicalFile();
            if (!candidate.equals(raw) || !root.equals(candidate.getParentFile())) {
                throw new IllegalArgumentException("Invalid task input path");
            }
            return candidate;
        } catch (IOException failure) {
            throw new IllegalArgumentException("Invalid task input path", failure);
        }
    }

    private static void requireTaskId(String taskId) {
        if (taskId == null || !taskId.matches(UUID_PATTERN)
                || !UUID.fromString(taskId).toString().equals(taskId)) {
            throw new IllegalArgumentException("Invalid task id");
        }
    }

    private static Uri parseContentUri(String input) {
        Uri uri = Uri.parse(input);
        if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || uri.getAuthority().isEmpty() || uri.getUserInfo() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException("Invalid content input URI");
        }
        return uri;
    }

    private void ensureTaskDirectory(File taskDir) throws IOException {
        if (taskDir.exists()) {
            if (!taskDir.isDirectory()) throw new IOException("Task input path is not a directory");
            return;
        }
        if (!taskDir.mkdirs() && !taskDir.isDirectory()) {
            throw new IOException("Task input directory unavailable");
        }
    }

    private void removeStaleStage(File stage) throws IOException {
        if (!stage.exists()) return;
        if (stage.isDirectory() || !stage.delete()) {
            throw new IOException("Stale task input stage could not be removed");
        }
    }

    private static void validateTaskEntries(File taskDir) throws IOException {
        validateTaskFiles(taskDir);
    }

    private static File[] validateTaskFiles(File taskDir) throws IOException {
        File[] files = taskDir.listFiles();
        if (files == null) throw new IOException("Task input directory unreadable");
        for (File file : files) {
            String name = file.getName();
            if (!INPUT.equals(name) && !STAGE.equals(name)
                    && !META.equals(name) && !META_STAGE.equals(name)) {
                throw new IOException("Unexpected task input entry");
            }
            if ((META.equals(name) || META_STAGE.equals(name))
                    && file.length() >= MAX_META_BYTES) {
                throw new InputLimitException("Task input metadata exceeds quota");
            }
            File canonical = file.getCanonicalFile();
            if (!canonical.equals(file.getAbsoluteFile())
                    || !canonical.getParentFile().equals(taskDir)
                    || !canonical.isFile()) {
                throw new IOException("Invalid task input entry");
            }
        }
        return files;
    }

    private static void deleteTaskFiles(File taskDir, File[] files) throws IOException {
        for (File file : files) {
            if (!file.delete()) throw new IOException("Task input file could not be removed");
        }
        if (!taskDir.delete()) throw new IOException("Task input directory could not be removed");
    }

    private static void cleanupStages(File stage, File metaStage) {
        synchronized (FILE_LOCK) {
            deleteQuietly(stage);
            deleteQuietly(metaStage);
        }
    }

    private long existingPayloadBytes(File taskDir, File finalFile) throws IOException {
        if (!finalFile.exists()) return 0;
        File canonical = finalFile.getCanonicalFile();
        if (!canonical.equals(finalFile.getAbsoluteFile())
                || !canonical.getParentFile().equals(taskDir)
                || !canonical.isFile()) {
            throw new IOException("Existing task input is not a regular file");
        }
        if (canonical.length() > MAX_TASK_BYTES) {
            throw new InputLimitException("Existing task input exceeds quota");
        }
        return canonical.length();
    }

    private long existingMetadataBytes(File taskDir, File metaFile) throws IOException {
        if (!metaFile.exists()) return 0;
        File canonical = metaFile.getCanonicalFile();
        if (!canonical.equals(metaFile.getAbsoluteFile())
                || !canonical.getParentFile().equals(taskDir)
                || !canonical.isFile()) {
            throw new IOException("Existing task metadata is not a regular file");
        }
        if (canonical.length() >= MAX_META_BYTES) {
            throw new InputLimitException("Existing task metadata exceeds quota");
        }
        return canonical.length();
    }

    private long payloadBytesExcluding(String excludedTaskId) throws IOException {
        File[] children = root.listFiles();
        if (children == null) throw new IOException("Input root unreadable");
        long total = 0;
        for (File child : children) {
            String name = child.getName();
            if (!name.matches(UUID_PATTERN)) {
                throw new IOException("Invalid input task entry");
            }
            if (name.equals(excludedTaskId)) continue;
            File taskDir;
            try {
                taskDir = safeTaskDirectory(name);
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Invalid input task entry", invalid);
            }
            if (!taskDir.equals(child.getAbsoluteFile()) || !taskDir.isDirectory()) {
                throw new IOException("Invalid input task entry");
            }
            File[] files = child.listFiles();
            if (files == null) throw new IOException("Input task directory unreadable");
            long taskTotal = 0;
            for (File file : files) {
                String fileName = file.getName();
                if (!INPUT.equals(fileName) && !STAGE.equals(fileName)
                        && !META.equals(fileName) && !META_STAGE.equals(fileName)) {
                    throw new IOException("Unexpected task input entry");
                }
                File canonical = file.getCanonicalFile();
                if (!canonical.equals(file.getAbsoluteFile())
                        || !canonical.getParentFile().equals(taskDir)
                        || !canonical.isFile()) {
                    throw new IOException("Invalid task input entry");
                }
                long length = canonical.length();
                if ((META.equals(fileName) || META_STAGE.equals(fileName))
                        && length >= MAX_META_BYTES) {
                    throw new InputLimitException("Task input metadata exceeds quota");
                }
                if (length < 0 || total > Long.MAX_VALUE - length) {
                    throw new IOException("Input size overflow");
                }
                total += length;
                if (taskTotal > MAX_TASK_BYTES - length) {
                    throw new IOException("Task input exceeds quota");
                }
                taskTotal += length;
            }
        }
        return total;
    }

    private void copyBounded(Uri source, File stage, long limit, CopyControl control)
            throws IOException {
        AssetFileDescriptor descriptor = null;
        InputStream input = null;
        OutputStream output = null;
        try {
            control.checkCancelled();
            descriptor = resolver.openAssetFileDescriptor(
                    source, "r", control.signal);
            if (descriptor == null) throw new IOException("Input content stream unavailable");
            input = descriptor.createInputStream();
            if (input == null) throw new IOException("Input content stream unavailable");
            control.register(input);
            control.checkCancelled();
            output = new FileOutputStream(stage);
            byte[] buffer = new byte[COPY_BUFFER];
            long copied = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                control.checkCancelled();
                if (count == 0) throw new IOException("Input stream made no progress");
                if (copied > limit - count) {
                    throw new InputLimitException("Input exceeds storage quota");
                }
                output.write(buffer, 0, count);
                copied += count;
            }
            control.checkCancelled();
            if (output instanceof FileOutputStream) {
                ((FileOutputStream) output).getFD().sync();
            }
        } catch (OperationCanceledException cancelled) {
            InterruptedIOException interrupted =
                    new InterruptedIOException("Input copy cancelled");
            interrupted.initCause(cancelled);
            throw interrupted;
        } finally {
            if (input == null) closeQuietly(descriptor);
            else control.unregisterAndCloseAsync(input);
            closeQuietly(output);
        }
    }

    private Metadata sourceMetadata(Uri source, String requestedMime, CopyControl control) {
        String displayName = null;
        Cursor cursor = null;
        try {
            cursor = resolver.query(source,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null, control.signal);
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) displayName = cursor.getString(column);
            }
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException ignored) {
            // A provider may not expose display metadata; the safe fallback remains.
        } finally {
            if (cursor != null) cursor.close();
        }

        String mime = normalizeMime(requestedMime);
        if (mime == null) {
            try {
                mime = normalizeMime(resolver.getType(source));
            } catch (SecurityException denied) {
                throw denied;
            } catch (RuntimeException ignored) {
                mime = null;
            }
        }
        return new Metadata(safeDisplayName(displayName), mime == null ? "" : mime);
    }

    private static String safeDisplayName(String value) {
        if (value == null) return FALLBACK_NAME;
        StringBuilder safe = new StringBuilder(Math.min(value.length(), 255));
        for (int i = 0; i < value.length() && safe.length() < 255; i++) {
            char character = value.charAt(i);
            if (character == '/' || character == '\\'
                    || Character.isISOControl(character)) continue;
            safe.append(character);
        }
        String result = safe.toString().trim();
        return result.isEmpty() ? FALLBACK_NAME : result;
    }

    private static String normalizeMime(String value) {
        if (value == null) return null;
        String mime = value.trim();
        if (mime.isEmpty() || "*/*".equals(mime) || mime.length() > 255) return null;
        if (!mime.matches("[A-Za-z0-9!#$&^_.+*-]+/[A-Za-z0-9!#$&^_.+*-]+")) return null;
        return mime;
    }

    private static byte[] encodeMetadata(Metadata metadata) throws IOException {
        try {
            JSONObject json = new JSONObject()
                    .put("displayName", metadata.displayName)
                    .put("mimeType", metadata.mimeType);
            byte[] bytes = json.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length >= MAX_META_BYTES) {
                throw new InputLimitException("Task input metadata exceeds quota");
            }
            return bytes;
        } catch (JSONException failure) {
            throw new IOException("Task input metadata could not be encoded", failure);
        }
    }

    private Metadata readMetadata(String taskId) {
        File taskDir;
        try {
            taskDir = safeTaskDirectory(taskId);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        if (!taskDir.isDirectory()) return null;
        File metaFile = new File(taskDir, META);
        if (!metaFile.exists()) return null;
        try {
            File canonical = metaFile.getCanonicalFile();
            if (!canonical.equals(metaFile.getAbsoluteFile())
                    || !canonical.getParentFile().equals(taskDir)
                    || !canonical.isFile()) return null;
            byte[] bytes = readBounded(canonical, MAX_META_BYTES);
            JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            String displayName = safeDisplayName(json.optString("displayName", ""));
            String mime = normalizeMime(json.optString("mimeType", ""));
            return new Metadata(displayName, mime == null ? "" : mime);
        } catch (IOException | JSONException | RuntimeException invalid) {
            return null;
        }
    }

    private static byte[] readBounded(File file, int limit) throws IOException {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (count == 0) throw new IOException("Metadata stream made no progress");
                if ((long) total + count >= limit) {
                    throw new IOException("Metadata exceeds quota");
                }
                output.write(buffer, 0, count);
                total += count;
            }
            return output.toByteArray();
        }
    }

    private static void writeMetadataStage(File stage, byte[] bytes) throws IOException {
        if (bytes.length >= MAX_META_BYTES) {
            throw new InputLimitException("Task input metadata exceeds quota");
        }
        try (FileOutputStream output = new FileOutputStream(stage)) {
            output.write(bytes);
            output.getFD().sync();
        }
    }

    private static void moveStageToFinal(File stage, File finalFile) throws IOException {
        try {
            // POSIX rename within one private directory is atomic and replaces the final name.
            Os.rename(stage.getAbsolutePath(), finalFile.getAbsolutePath());
        } catch (ErrnoException failure) {
            throw new IOException("Atomic input staging failed", failure);
        }
    }

    private static void deleteQuietly(File file) {
        if (file.exists()) file.delete();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
            // The primary copy error, if any, is preserved.
        }
    }

    /** Explicit failure for per-task or aggregate storage limits. */
    public static final class InputLimitException extends IOException {
        private static final long serialVersionUID = 1L;

        public InputLimitException(String message) {
            super(message);
        }
    }

    /**
     * Thread-safe cancellation for one staging operation.
     *
     * cancel() never waits for filesystem locks or stream close. checkCancelled()
     * is called before every copy chunk and again while FILE_LOCK protects publish.
     */
    public static final class CopyControl {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final CancellationSignal signal = new CancellationSignal();
        private final Object inputLock = new Object();
        private InputStream input;

        /** Fast cancellation: set the flag, signal the resolver, and close asynchronously. */
        public void cancel() {
            if (!cancelled.compareAndSet(false, true)) return;
            InputStream opened;
            synchronized (inputLock) {
                opened = input;
                input = null;
            }
            cancelAsync(signal, opened);
        }

        public void checkCancelled() throws InterruptedIOException {
            if (cancelled.get() || signal.isCanceled()) {
                throw new InterruptedIOException("Input copy cancelled");
            }
        }

        private void register(InputStream opened) {
            if (opened == null) return;
            boolean closeNow = false;
            boolean conflict = false;
            synchronized (inputLock) {
                if (cancelled.get() || signal.isCanceled()) closeNow = true;
                else if (input == null) input = opened;
                else {
                    closeNow = true;
                    conflict = true;
                }
            }
            if (closeNow) closeAsync(opened);
            if (conflict) throw new IllegalStateException("CopyControl already has an open input");
        }

        private void unregisterAndCloseAsync(InputStream opened) {
            if (opened == null) return;
            boolean owned = false;
            synchronized (inputLock) {
                if (input == opened) {
                    input = null;
                    owned = true;
                }
            }
            if (owned) closeAsync(opened);
        }
    }

    private static void closeAsync(InputStream opened) {
        if (opened == null) return;
        INPUT_CLOSERS.execute(() -> closeQuietly(opened));
    }

    private static void cancelAsync(CancellationSignal signal, InputStream opened) {
        INPUT_CLOSERS.execute(() -> {
            try {
                signal.cancel();
            } finally {
                closeQuietly(opened);
            }
        });
    }

    private static final class RecoveryEntry {
        final String taskId;
        final File directory;
        final File[] files;
        final boolean interrupted;

        RecoveryEntry(String taskId, File directory, File[] files, boolean interrupted) {
            this.taskId = taskId;
            this.directory = directory;
            this.files = files;
            this.interrupted = interrupted;
        }
    }

    private static final class Metadata {
        final String displayName;
        final String mimeType;

        Metadata(String displayName, String mimeType) {
            this.displayName = displayName;
            this.mimeType = mimeType;
        }
    }
}
