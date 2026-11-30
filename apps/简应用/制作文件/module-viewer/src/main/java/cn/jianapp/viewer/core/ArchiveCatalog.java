package cn.jianapp.viewer.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads archive metadata without extracting member contents.
 *
 * <p>ZIP/JAR/APK use the ZIP central directory. TAR/TGZ support strict POSIX
 * ustar headers only. The catalog is intended for display; paths are validated
 * so they cannot later be treated as traversal or absolute paths.</p>
 */
public final class ArchiveCatalog {
    public static final long MAX_ARCHIVE_BYTES = 128L * 1024L * 1024L;
    public static final long MAX_TOTAL_BYTES = 512L * 1024L * 1024L;
    public static final int MAX_ENTRIES = 2000;
    public static final int MAX_COMPRESSION_RATIO = 100;

    private static final int TAR_BLOCK_BYTES = 512;
    private static final int MAX_NAME_CHARS = 1024;
    private static final int MAX_TAR_TRAILING_BYTES = 1024 * 1024;
    private static final Pattern WINDOWS_DRIVE = Pattern.compile("^[A-Za-z]:.*$");

    private ArchiveCatalog() {
    }

    /**
     * Reads a bounded catalog from an already-cached private file.
     *
     * @param archive regular archive file
     * @param kind one of {@code zip}, {@code tar}, or {@code tgz}
     */
    public static Catalog inspect(File archive, String kind) throws IOException {
        validateArchiveFile(archive);
        String normalizedKind = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        switch (normalizedKind) {
            case "zip":
                return inspectZip(archive);
            case "tar":
                return inspectTar(archive, false);
            case "tgz":
                return inspectTar(archive, true);
            default:
                throw new IOException("不支持的压缩包类型；首版仅支持 ZIP、TAR 和 TAR.GZ。");
        }
    }

    private static void validateArchiveFile(File archive) throws IOException {
        if (archive == null) {
            throw new IOException("没有收到压缩包文件。");
        }
        final boolean regular;
        final long length;
        try {
            regular = archive.isFile();
            length = regular ? archive.length() : -1L;
        } catch (SecurityException error) {
            throw new IOException("没有权限读取压缩包。", error);
        }
        if (!regular) {
            throw new IOException("压缩包不存在或不是普通文件。");
        }
        if (length <= 0L) {
            throw new IOException("压缩包为空或无法读取。");
        }
        if (length > MAX_ARCHIVE_BYTES) {
            throw new IOException("压缩包超过 128 MiB 的目录浏览限制。");
        }
    }

    private static Catalog inspectZip(File archive) throws IOException {
        ArrayList<Entry> entries = new ArrayList<>();
        long totalBytes = 0L;
        long totalCompressedBytes = 0L;
        try (ZipFile zip = new ZipFile(archive)) {
            checkInterrupted();
            if (zip.size() > MAX_ENTRIES) {
                throw new IOException("压缩包条目超过 2000 个，已停止读取。");
            }
            Enumeration<? extends ZipEntry> source = zip.entries();
            while (source.hasMoreElements()) {
                checkInterrupted();
                if (entries.size() >= MAX_ENTRIES) {
                    throw new IOException("压缩包条目超过 2000 个，已停止读取。");
                }
                ZipEntry item = source.nextElement();
                String name = validateEntryName(item.getName());
                boolean directory = item.isDirectory() || name.endsWith("/");
                long size = item.getSize();
                if (size < 0L) {
                    throw new IOException("压缩包条目大小无效：" + name);
                }
                if (directory) {
                    if (size != 0L) {
                        throw new IOException("压缩包目录条目声明了文件内容，已停止读取：" + name);
                    }
                } else {
                    long compressed = item.getCompressedSize();
                    if (compressed < 0L || compressed > archive.length()) {
                        throw new IOException("压缩包条目大小无效：" + name);
                    }
                    validateMemberExpansion(name, size, compressed, archive.length());
                    totalBytes = checkedAdd(totalBytes, size, "压缩包展开总量");
                    if (totalBytes > MAX_TOTAL_BYTES) {
                        throw new IOException("压缩包展开后超过 512 MiB，已停止读取。");
                    }
                    totalCompressedBytes = checkedAdd(
                            totalCompressedBytes, compressed, "压缩包压缩数据总量");
                }
                entries.add(new Entry(name, size, directory));
            }
        } catch (IOException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IOException("ZIP 压缩包损坏或目录结构异常。", error);
        }
        validateAggregateRatio(totalBytes, totalCompressedBytes);
        return new Catalog(entries, totalBytes);
    }

    private static Catalog inspectTar(File archive, boolean gzip) throws IOException {
        ArrayList<Entry> entries = new ArrayList<>();
        long totalBytes = 0L;
        boolean ended = false;
        try (InputStream base = new BufferedInputStream(new FileInputStream(archive), 32 * 1024);
             InputStream input = gzip ? new GZIPInputStream(base, 32 * 1024) : base) {
            int zeroBlocks = 0;
            while (!ended) {
                checkInterrupted();
                byte[] header = readTarHeader(input);
                if (header == null) {
                    throw new IOException("TAR 压缩包缺少结束块，可能已截断。");
                }
                if (isZeroBlock(header)) {
                    zeroBlocks++;
                    if (zeroBlocks == 2) {
                        drainTrailingPadding(input);
                        ended = true;
                    }
                    continue;
                }
                if (zeroBlocks != 0) {
                    throw new IOException("TAR 结束块后仍有非零数据。");
                }
                if (entries.size() >= MAX_ENTRIES) {
                    throw new IOException("压缩包条目超过 2000 个，已停止读取。");
                }

                validateTarChecksum(header);
                validateTarMagic(header);
                String name = validateEntryName(tarName(header));
                String linkName = decodeTarField(header, 157, 100, "链接名").trim();
                char type = (char) (header[156] & 0xff);
                boolean directory = type == '5';
                boolean regular = type == 0 || type == '0' || type == '7';
                if (!directory && !regular) {
                    if (type == '1') {
                        throw new IOException("TAR 硬链接条目不受支持：" + name);
                    }
                    if (type == '2') {
                        throw new IOException("TAR 符号链接条目不受支持：" + name);
                    }
                    if (type == 'x' || type == 'g') {
                        throw new IOException("TAR PAX 扩展条目不受支持：" + name);
                    }
                    if (type == 'L' || type == 'K') {
                        throw new IOException("TAR GNU 长名扩展不受支持：" + name);
                    }
                    throw new IOException("TAR 条目类型不受支持：" + name);
                }
                if (regular && name.endsWith("/")) {
                    throw new IOException("TAR 普通文件使用了目录路径：" + name);
                }
                if (!linkName.isEmpty()) {
                    throw new IOException("TAR 普通条目包含链接目标，已停止读取：" + name);
                }

                long size = parseTarOctal(header, 124, 12, "条目大小");
                if (directory && size != 0L) {
                    throw new IOException("TAR 目录条目声明了文件内容，已停止读取：" + name);
                }
                if (size < 0L) {
                    throw new IOException("TAR 条目大小无效：" + name);
                }
                if (regular) {
                    validateMemberExpansion(name, size, archive.length(), archive.length());
                    totalBytes = checkedAdd(totalBytes, size, "压缩包展开总量");
                    if (totalBytes > MAX_TOTAL_BYTES) {
                        throw new IOException("压缩包展开后超过 512 MiB，已停止读取。");
                    }
                    // Stop cumulative bombs before skipping this member's payload.
                    validateAggregateRatio(totalBytes, archive.length());
                }
                entries.add(new Entry(name, size, directory));
                skipTarData(input, size);
            }
        } catch (IOException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IOException("TAR 压缩包损坏或目录结构异常。", error);
        }
        validateAggregateRatio(totalBytes, archive.length());
        return new Catalog(entries, totalBytes);
    }

    private static byte[] readTarHeader(InputStream input) throws IOException {
        byte[] header = new byte[TAR_BLOCK_BYTES];
        int first = input.read();
        if (first < 0) {
            return null;
        }
        header[0] = (byte) first;
        readFully(input, header, 1, TAR_BLOCK_BYTES - 1);
        return header;
    }

    private static void readFully(InputStream input, byte[] target, int offset, int length)
            throws IOException {
        while (length > 0) {
            checkInterrupted();
            int count = input.read(target, offset, length);
            if (count < 0) {
                throw new IOException("TAR 压缩包在读取头部时意外结束。");
            }
            if (count == 0) {
                continue;
            }
            offset += count;
            length -= count;
        }
    }

    private static boolean isZeroBlock(byte[] block) {
        for (byte value : block) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }

    private static void validateTarChecksum(byte[] header) throws IOException {
        long expected = parseTarOctal(header, 148, 8, "校验和");
        long actual = 0L;
        for (int index = 0; index < header.length; index++) {
            actual += index >= 148 && index < 156 ? 32 : header[index] & 0xff;
        }
        if (actual != expected) {
            throw new IOException("TAR 头部校验和不匹配，压缩包可能已损坏。");
        }
    }

    private static void validateTarMagic(byte[] header) throws IOException {
        boolean magic = header[257] == 'u'
                && header[258] == 's'
                && header[259] == 't'
                && header[260] == 'a'
                && header[261] == 'r'
                && header[262] == 0;
        boolean version = (header[263] == '0' && header[264] == '0')
                || (header[263] == 0 && header[264] == 0);
        if (!magic || !version) {
            throw new IOException("TAR 仅支持标准 POSIX ustar 格式。");
        }
    }

    private static String tarName(byte[] header) throws IOException {
        String name = decodeTarField(header, 0, 100, "条目名").trim();
        String prefix = decodeTarField(header, 345, 155, "条目路径前缀").trim();
        if (prefix.isEmpty()) {
            return name;
        }
        if (name.isEmpty()) {
            throw new IOException("TAR 条目缺少文件名。");
        }
        return prefix + "/" + name;
    }

    private static String decodeTarField(byte[] source, int offset, int length, String label)
            throws IOException {
        int end = offset;
        int limit = offset + length;
        while (end < limit && source[end] != 0) {
            end++;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(source, offset, end - offset))
                    .toString();
        } catch (CharacterCodingException error) {
            throw new IOException("TAR " + label + "不是有效的 UTF-8 文本。", error);
        }
    }

    private static long parseTarOctal(byte[] source, int offset, int length, String label)
            throws IOException {
        long value = 0L;
        boolean digitSeen = false;
        boolean paddingStarted = false;
        for (int index = offset; index < offset + length; index++) {
            int current = source[index] & 0xff;
            if (current == 0) {
                paddingStarted = true;
                continue;
            }
            if (current == ' ') {
                if (digitSeen) {
                    paddingStarted = true;
                }
                continue;
            }
            if (current < '0' || current > '7') {
                throw new IOException("TAR " + label + "不是有效的八进制数。");
            }
            if (paddingStarted) {
                throw new IOException("TAR " + label + "包含不连续的八进制数字。");
            }
            digitSeen = true;
            if (value > (Long.MAX_VALUE - (current - '0')) / 8L) {
                throw new IOException("TAR " + label + "数值过大。");
            }
            value = value * 8L + (current - '0');
        }
        if (!digitSeen) {
            throw new IOException("TAR " + label + "缺失。");
        }
        return value;
    }

    private static void skipTarData(InputStream input, long size) throws IOException {
        long padding = (TAR_BLOCK_BYTES - (size % TAR_BLOCK_BYTES)) % TAR_BLOCK_BYTES;
        if (size > Long.MAX_VALUE - padding) {
            throw new IOException("TAR 条目大小溢出。");
        }
        skipFully(input, size + padding);
    }

    private static void skipFully(InputStream input, long length) throws IOException {
        byte[] scratch = new byte[8192];
        long remaining = length;
        while (remaining > 0L) {
            checkInterrupted();
            long request = Math.min(remaining, 32L * 1024L);
            long skipped = input.skip(request);
            if (skipped > 0L) {
                remaining -= skipped;
                continue;
            }
            int count = input.read(scratch, 0, (int) Math.min(scratch.length, remaining));
            if (count < 0) {
                throw new IOException("TAR 压缩包在读取条目内容时意外结束。");
            }
            if (count > 0) {
                remaining -= count;
            }
        }
    }

    private static void drainTrailingPadding(InputStream input) throws IOException {
        byte[] scratch = new byte[8192];
        int total = 0;
        int count;
        while ((count = input.read(scratch)) >= 0) {
            checkInterrupted();
            if (count == 0) {
                continue;
            }
            total += count;
            if (total > MAX_TAR_TRAILING_BYTES) {
                throw new IOException("TAR 结束块后的填充数据超过 1 MiB。");
            }
            for (int index = 0; index < count; index++) {
                if (scratch[index] != 0) {
                    throw new IOException("TAR 结束块后存在非零数据。");
                }
            }
        }
    }

    private static void validateMemberExpansion(
            String name, long size, long compressed, long archiveBytes) throws IOException {
        if (size > MAX_TOTAL_BYTES) {
            throw new IOException("压缩包条目展开后超过 512 MiB：" + name);
        }
        if (compressed <= 0L) {
            if (size > 0L) {
                throw new IOException("压缩包条目缺少有效压缩数据大小：" + name);
            }
            return;
        }
        if (compressed > archiveBytes) {
            throw new IOException("压缩包条目压缩大小超过源文件大小：" + name);
        }
        if (size > compressed * (long) MAX_COMPRESSION_RATIO) {
            throw new IOException("压缩包条目压缩比超过 100:1，已停止读取：" + name);
        }
    }

    private static void validateAggregateRatio(long expanded, long compressed)
            throws IOException {
        if (expanded <= 0L) {
            return;
        }
        if (compressed <= 0L || expanded > compressed * (long) MAX_COMPRESSION_RATIO) {
            throw new IOException("压缩包整体压缩比超过 100:1，已停止读取。");
        }
    }

    private static long checkedAdd(long left, long right, String label) throws IOException {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException error) {
            throw new IOException(label + "数值溢出。", error);
        }
    }

    private static String validateEntryName(String raw) throws IOException {
        if (raw == null || raw.isEmpty()) {
            throw new IOException("压缩包包含空文件名。");
        }
        if (raw.length() > MAX_NAME_CHARS) {
            throw new IOException("压缩包条目名超过 1024 个字符。");
        }
        if (raw.indexOf('\0') >= 0 || raw.indexOf('\\') >= 0) {
            throw new IOException("压缩包条目名包含不安全的空字符或反斜线。");
        }
        for (int index = 0; index < raw.length();) {
            int current = raw.codePointAt(index);
            if (Character.isISOControl(current) || Character.getType(current) == Character.FORMAT) {
                throw new IOException("压缩包条目名包含控制或格式字符。");
            }
            index += Character.charCount(current);
        }
        if (raw.charAt(0) == '/' || WINDOWS_DRIVE.matcher(raw).matches()) {
            throw new IOException("压缩包包含绝对路径条目：" + raw);
        }
        String checked = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        if (checked.isEmpty()) {
            throw new IOException("压缩包包含无效的根目录条目。");
        }
        String[] segments = checked.split("/", -1);
        for (String segment : segments) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IOException("压缩包包含路径穿越或未规范化条目：" + raw);
            }
        }
        return raw;
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("已取消读取压缩包目录。");
        }
    }

    public static final class Catalog {
        private final List<Entry> entries;
        private final long totalBytes;

        private Catalog(List<Entry> entries, long totalBytes) {
            this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
            this.totalBytes = totalBytes;
        }

        public List<Entry> entries() {
            return entries;
        }

        public long totalBytes() {
            return totalBytes;
        }
    }

    public static final class Entry {
        private final String name;
        private final long size;
        private final boolean directory;

        private Entry(String name, long size, boolean directory) {
            this.name = name;
            this.size = size;
            this.directory = directory;
        }

        public String name() {
            return name;
        }

        public long size() {
            return size;
        }

        public boolean directory() {
            return directory;
        }
    }
}
