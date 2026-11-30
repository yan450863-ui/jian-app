package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Atomic, app-private persistence for editable text copies. Source URIs are never stored. */
public final class TextDraftStore {
    static final int MAX_CONTENT_CHARS = 200_000;
    static final int MAX_CONTENT_BYTES = 2 * 1024 * 1024;
    private static final int MAGIC = 0x4A445231; // JDR1
    private static final int VERSION = 1;
    private static final int MAX_ID_BYTES = 128;
    private static final int MAX_NAME_BYTES = 1024;
    private static final int MAX_EXTENSION_BYTES = 32;
    private static final int MAX_MIME_BYTES = 127;
    private static final String SUFFIX = ".draft";

    private TextDraftStore() { }

    /** Workbench-facing metadata; no source URI or draft content is exposed. */
    public static final class DraftSummary {
        public final String id;
        public final String name;
        public final String extension;
        public final long updatedAt;
        public final int characters;

        private DraftSummary(
                String id,
                String name,
                String extension,
                long updatedAt,
                int characters) {
            this.id = id;
            this.name = name;
            this.extension = extension;
            this.updatedAt = updatedAt;
            this.characters = characters;
        }
    }

    static final class Draft {
        final String id;
        final String name;
        final String extension;
        final String mime;
        final String content;
        final boolean sourceCopy;
        final long updatedAt;

        Draft(
                String id,
                String name,
                String extension,
                String mime,
                String content,
                boolean sourceCopy,
                long updatedAt) {
            this.id = id;
            this.name = name;
            this.extension = extension;
            this.mime = mime;
            this.content = content;
            this.sourceCopy = sourceCopy;
            this.updatedAt = updatedAt;
        }
    }

    /** An old snapshot attempted to replace a newer committed revision. */
    static final class ConflictException extends IOException {
        private static final long serialVersionUID = 1L;
        final long expectedRevision;
        final long actualRevision;

        ConflictException(long expectedRevision, long actualRevision) {
            super("草稿已被其他编辑更新，当前修改未覆盖磁盘版本。");
            this.expectedRevision = expectedRevision;
            this.actualRevision = actualRevision;
        }
    }

    /** Newest first. Corrupt or unsupported draft files are skipped. */
    public static List<DraftSummary> list(Context context) {
        File directory = directory(context);
        File[] files = directory.listFiles(
                (parent, name) -> name != null && name.endsWith(SUFFIX));
        if (files == null || files.length == 0) return Collections.emptyList();
        ArrayList<DraftSummary> result = new ArrayList<>();
        synchronized (TextDraftStore.class) {
            for (File file : files) {
                try (FileInputStream raw = new AtomicFile(file).openRead();
                     DataInputStream input = new DataInputStream(raw)) {
                    Header header = readHeader(input);
                    String fileId = file.getName().substring(
                            0, file.getName().length() - SUFFIX.length());
                    if (fileId.equals(header.id)) {
                        result.add(new DraftSummary(
                                header.id,
                                header.name,
                                header.extension,
                                header.updatedAt,
                                header.characters));
                    }
                } catch (IOException | RuntimeException ignored) {
                    // A single damaged draft must not hide healthy drafts from the workbench.
                }
            }
        }
        result.sort(Comparator
                .comparingLong((DraftSummary item) -> item.updatedAt)
                .reversed()
                .thenComparing(item -> item.name, String.CASE_INSENSITIVE_ORDER));
        return Collections.unmodifiableList(result);
    }

    static Draft load(Context context, String id) throws IOException {
        validateId(id);
        File file = file(context, id);
        if (!file.isFile()) throw new IOException("草稿不存在或已被清理。");
        synchronized (TextDraftStore.class) {
            try (FileInputStream raw = new AtomicFile(file).openRead();
                 DataInputStream input = new DataInputStream(raw)) {
                Header header = readHeader(input);
                if (!id.equals(header.id)) throw new IOException("草稿标识不匹配。");
                if (header.contentBytes < 0 || header.contentBytes > MAX_CONTENT_BYTES) {
                    throw new IOException("草稿内容长度无效。");
                }
                byte[] bytes = readExact(input, header.contentBytes, "草稿内容");
                String content = decodeUtf8(bytes, "草稿内容");
                if (content.length() != header.characters) {
                    throw new IOException("草稿字符数校验失败。");
                }
                return new Draft(
                        header.id,
                        header.name,
                        header.extension,
                        header.mime,
                        content,
                        header.sourceCopy,
                        header.updatedAt);
            } catch (IOException error) {
                throw new IOException("无法恢复草稿：" + safeMessage(error), error);
            }
        }
    }

    static long save(Context context, Draft draft) throws IOException {
        return saveInternal(context, draft, 0L, true);
    }

    /** Compare-and-swap save. expectedRevision=0 is valid only when creating a new draft. */
    static long save(Context context, Draft draft, long expectedRevision) throws IOException {
        if (expectedRevision < 0L) throw new IOException("草稿修订号无效。");
        return saveInternal(context, draft, expectedRevision, false);
    }

    private static long saveInternal(
            Context context,
            Draft draft,
            long expectedRevision,
            boolean legacyCreateOnly) throws IOException {
        if (draft == null) throw new IOException("没有可保存的草稿。");
        validateId(draft.id);
        validateText(draft.name, MAX_NAME_BYTES, "名称");
        validateText(draft.extension, MAX_EXTENSION_BYTES, "后缀");
        validateText(draft.mime, MAX_MIME_BYTES, "类型");
        if (draft.content == null || draft.content.length() > MAX_CONTENT_CHARS) {
            throw new IOException("草稿超过 20 万字符上限。");
        }
        byte[] content = draft.content.getBytes(StandardCharsets.UTF_8);
        if (content.length > MAX_CONTENT_BYTES) throw new IOException("草稿内容超过 2 MiB。");
        File directory = directory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("无法建立本机草稿目录。");
        }
        synchronized (TextDraftStore.class) {
            File target = file(context, draft.id);
            Header current = target.isFile() ? readCurrentHeader(target) : null;
            if (current != null) {
                if (legacyCreateOnly) {
                    throw new ConflictException(draft.updatedAt, current.updatedAt);
                }
                if (expectedRevision <= 0L || expectedRevision != current.updatedAt) {
                    throw new ConflictException(expectedRevision, current.updatedAt);
                }
            } else if (expectedRevision != 0L) {
                throw new ConflictException(expectedRevision, 0L);
            }
            long updatedAt;
            if (current == null) {
                updatedAt = expectedRevision > 0L ? expectedRevision
                        : draft.updatedAt > 0L ? draft.updatedAt : nextRevision(null);
            } else {
                updatedAt = nextRevision(current);
            }
            AtomicFile atomic = new AtomicFile(target);
            FileOutputStream output = null;
            try {
                output = atomic.startWrite();
                DataOutputStream data = new DataOutputStream(output);
                data.writeInt(MAGIC);
                data.writeInt(VERSION);
                writeString(data, draft.id, MAX_ID_BYTES);
                writeString(data, draft.name, MAX_NAME_BYTES);
                writeString(data, draft.extension, MAX_EXTENSION_BYTES);
                writeString(data, draft.mime, MAX_MIME_BYTES);
                data.writeLong(updatedAt);
                data.writeInt(draft.content.length());
                data.writeInt(content.length);
                data.writeBoolean(draft.sourceCopy);
                data.write(content);
                data.flush();
                atomic.finishWrite(output);
                output = null;
                return updatedAt;
            } catch (IOException | RuntimeException error) {
                if (output != null) atomic.failWrite(output);
                if (error instanceof IOException) throw (IOException) error;
                throw new IOException("写入本机草稿失败。", error);
            }
        }
    }

    private static Header readCurrentHeader(File target) throws IOException {
        try (FileInputStream raw = new AtomicFile(target).openRead();
             DataInputStream input = new DataInputStream(raw)) {
            return readHeader(input);
        } catch (IOException error) {
            throw new IOException("无法校验本机草稿修订，已拒绝覆盖。", error);
        }
    }

    private static long nextRevision(Header current) throws IOException {
        long now = Math.max(1L, System.currentTimeMillis());
        if (current == null) return now;
        if (current.updatedAt == Long.MAX_VALUE) throw new IOException("草稿修订号已耗尽。");
        return Math.max(now, current.updatedAt + 1L);
    }

    private static Header readHeader(DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC) throw new IOException("不是支持的草稿文件。");
        if (input.readInt() != VERSION) throw new IOException("草稿版本不受支持。");
        String id = readString(input, MAX_ID_BYTES, "草稿标识");
        validateId(id);
        String name = readString(input, MAX_NAME_BYTES, "名称");
        String extension = readString(input, MAX_EXTENSION_BYTES, "后缀");
        String mime = readString(input, MAX_MIME_BYTES, "类型");
        long updatedAt = input.readLong();
        int characters = input.readInt();
        int contentBytes = input.readInt();
        boolean sourceCopy = input.readBoolean();
        if (updatedAt <= 0 || characters < 0 || characters > MAX_CONTENT_CHARS
                || contentBytes < 0 || contentBytes > MAX_CONTENT_BYTES) {
            throw new IOException("草稿元数据无效。");
        }
        return new Header(
                id,
                name,
                extension,
                mime,
                updatedAt,
                characters,
                contentBytes,
                sourceCopy);
    }

    private static String readString(DataInputStream input, int limit, String label)
            throws IOException {
        int length = input.readInt();
        if (length < 0 || length > limit) throw new IOException(label + "长度无效。");
        byte[] bytes = readExact(input, length, label);
        return decodeUtf8(bytes, label);
    }

    private static byte[] readExact(DataInputStream input, int length, String label)
            throws IOException {
        byte[] bytes = new byte[length];
        int offset = 0;
        while (offset < length) {
            int count = input.read(bytes, offset, length - offset);
            if (count < 0) throw new EOFException(label + "不完整。");
            if (count == 0) continue;
            offset += count;
        }
        return bytes;
    }

    private static void writeString(DataOutputStream output, String value, int limit)
            throws IOException {
        validateText(value, limit, "草稿字段");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static String decodeUtf8(byte[] bytes, String label) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException error) {
            throw new IOException(label + "不是有效 UTF-8。", error);
        }
    }

    private static void validateText(String value, int byteLimit, String label)
            throws IOException {
        if (value == null || value.isEmpty()
                || value.getBytes(StandardCharsets.UTF_8).length > byteLimit) {
            throw new IOException(label + "为空或过长。");
        }
    }

    private static void validateId(String id) throws IOException {
        try {
            UUID parsed = UUID.fromString(id);
            if (!parsed.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException | NullPointerException error) {
            throw new IOException("草稿标识无效。", error);
        }
    }

    private static File directory(Context context) {
        return new File(context.getNoBackupFilesDir(), "viewer-text-drafts");
    }

    private static File file(Context context, String id) throws IOException {
        validateId(id);
        return new File(directory(context), id + SUFFIX);
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return "草稿文件损坏或无法读取。";
        if (message.contains("content:") || message.contains("file:")
                || message.contains("/") || message.contains("\\")) {
            return "草稿文件损坏或无法读取。";
        }
        return message.length() > 180 ? message.substring(0, 180) : message;
    }

    private static final class Header {
        final String id;
        final String name;
        final String extension;
        final String mime;
        final long updatedAt;
        final int characters;
        final int contentBytes;
        final boolean sourceCopy;

        Header(
                String id,
                String name,
                String extension,
                String mime,
                long updatedAt,
                int characters,
                int contentBytes,
                boolean sourceCopy) {
            this.id = id;
            this.name = name;
            this.extension = extension;
            this.mime = mime;
            this.updatedAt = updatedAt;
            this.characters = characters;
            this.contentBytes = contentBytes;
            this.sourceCopy = sourceCopy;
        }
    }
}
