// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Blocking archive operations on task-private files only. Call from a worker, never the UI thread.
 * All input and output paths must be beneath Control.workspace. Source files are read-only.
 * The caller stages authorized URI inputs here and commits verified outputs to SAF separately.
 */
public final class ArchiveEngine {
    private ArchiveEngine() { }

    public enum Format { ZIP, SEVEN_Z, RAR }
    public enum Phase { SCANNING, READING, WRITING, VERIFYING }
    public enum ErrorCode {
        INVALID_INPUT, UNSAFE_PATH, DUPLICATE_ENTRY, UNSUPPORTED, PASSWORD_REQUIRED,
        INVALID_PASSWORD_OR_CORRUPT, LIMIT_EXCEEDED, OUTPUT_EXISTS, SOURCE_CHANGED,
        CANCELLED, IO_ERROR
    }

    public static final class ArchiveException extends IOException {
        public final ErrorCode code;
        public ArchiveException(ErrorCode code, String message) { super(message); this.code = code; }
        public ArchiveException(ErrorCode code, String message, Throwable cause) { super(message, cause); this.code = code; }
    }

    /** A staged file or directory and its relative name inside the new archive. */
    public static final class Source {
        public final File file;
        public final String name;
        public Source(File file, String name) { this.file = file; this.name = name; }
    }

    public static final class Limits {
        public static final Limits DEFAULT = new Limits(2L << 30, 4L << 30, 4L << 30,
                20_000, 32, 64 * 1024, 32L << 20);
        public final long maxArchiveBytes, maxExpandedBytes, maxEntryBytes, maxMetadataBytes;
        public final int maxEntries, maxDepth, dictionaryKiB;
        public Limits(long maxArchiveBytes, long maxExpandedBytes, long maxEntryBytes,
                      int maxEntries, int maxDepth, int dictionaryKiB, long maxMetadataBytes) {
            if (maxArchiveBytes <= 0 || maxExpandedBytes <= 0 || maxEntryBytes <= 0
                    || maxEntries <= 0 || maxDepth <= 0 || dictionaryKiB <= 0 || maxMetadataBytes <= 0)
                throw new IllegalArgumentException("资源预算必须大于零");
            this.maxArchiveBytes = maxArchiveBytes; this.maxExpandedBytes = maxExpandedBytes;
            this.maxEntryBytes = maxEntryBytes; this.maxEntries = maxEntries; this.maxDepth = maxDepth;
            this.dictionaryKiB = dictionaryKiB; this.maxMetadataBytes = maxMetadataBytes;
        }
    }

    /** One control per operation. Do not share a workspace with an untrusted writer. */
    public static final class Control {
        public final File workspace;
        public final Limits limits;
        /** Null follows the ZIP UTF-8 flag/CP437 default; an explicit charset overrides it. */
        public final Charset zipCharset;
        private final AtomicBoolean cancelled = new AtomicBoolean();
        public Control(File workspace) { this(workspace, Limits.DEFAULT, null); }
        public Control(File workspace, Limits limits) { this(workspace, limits, null); }
        public Control(File workspace, Limits limits, Charset zipCharset) {
            if (workspace == null || limits == null) throw new IllegalArgumentException("缺少任务工作区或预算");
            this.workspace = workspace; this.limits = limits; this.zipCharset = zipCharset;
        }
        public void cancel() { cancelled.set(true); }
        public boolean isCancelled() { return cancelled.get() || Thread.currentThread().isInterrupted(); }
    }

    /** Worker-thread callback. totalBytes=-1 means unknown; exceptions abort the operation. */
    @FunctionalInterface public interface Progress {
        void onProgress(Phase phase, String entryName, long completedBytes, long totalBytes, int completedEntries);
        Progress NONE = (phase, name, completed, total, entries) -> { };
    }

    public static final class Entry {
        /** encrypted is a detected fact; 7z encryption may be learned only when its stream is opened. */
        public final String name;
        public final boolean directory, encrypted;
        /** Declared bytes, -1 for an unknown size. Actual extraction is always budgeted. */
        public final long size;
        public Entry(String name, boolean directory, long size, boolean encrypted) {
            this.name = name; this.directory = directory; this.size = size; this.encrypted = encrypted;
        }
    }

    public static final class Catalog {
        public final Format format;
        public final List<Entry> entries;
        public final long declaredBytes;
        public final boolean encrypted;
        /** False for 7z metadata-only listing; encrypted=false is then not proof of plaintext. */
        public final boolean encryptionKnown;
        Catalog(Format format, List<Entry> entries, long declaredBytes, boolean encrypted) {
            this.format = format; this.entries = immutable(entries);
            this.declaredBytes = declaredBytes; this.encrypted = encrypted; this.encryptionKnown = format != Format.SEVEN_Z;
        }
    }

    public static final class Output {
        public final String name;
        public final File file;
        public final boolean directory;
        public final long size;
        Output(String name, File file, boolean directory, long size) {
            this.name = name; this.file = file; this.directory = directory; this.size = size;
        }
    }

    public static final class Extraction {
        public final File root;
        /** Includes explicit and implicit directories, each once, for a later SAF commit. */
        public final List<Output> outputs;
        public final long totalBytes;
        Extraction(File root, List<Output> outputs, long totalBytes) {
            this.root = root; this.outputs = immutable(outputs); this.totalBytes = totalBytes;
        }
    }

    /** ZIP/7z creation only; destination must not exist. Directory sources recurse without links. */
    public static File create(List<Source> sources, File destination, Format format, char[] password,
                              Control control, Progress progress) throws ArchiveException {
        return ArchiveOperations.create(sources, destination, format, password, control, progress);
    }

    /** Detects by signature. Listing validates metadata, not payload CRC; encrypted RAR is refused. */
    public static Catalog inspect(File archive, char[] password, Control control) throws ArchiveException {
        return ArchiveOperations.inspect(archive, password, control);
    }

    /** All entries; newOutputRoot must not exist. Returns only after EOF/CRC/authentication checks. */
    public static Extraction extract(File archive, File newOutputRoot, char[] password,
                                     Control control, Progress progress) throws ArchiveException {
        return ArchiveOperations.extract(archive, newOutputRoot, password, control, progress);
    }

    /** First release: no split volumes, links/special files, encrypted RAR or 7z encrypted headers. */
    public static String capabilities() {
        return "ZIP/ZIP64：浏览、解压、创建（Store/Deflate、AES；传统加密可解压）；"
                + "7z：浏览、解压、创建（LZMA2，可选内容 AES，创建时文件名可见）；"
                + "RAR：普通未加密归档浏览、解压。首版不支持分卷、链接、特殊文件、7z 加密文件名或 RAR 创建。";
    }

    private static <T> List<T> immutable(List<T> source) {
        return Collections.unmodifiableList(new ArrayList<>(source));
    }
}
