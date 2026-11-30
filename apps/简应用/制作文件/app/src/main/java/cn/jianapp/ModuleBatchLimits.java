package cn.jianapp;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Bounded ZIP inspection and copying shared by batch module discovery. */
public final class ModuleBatchLimits {
    public static final long MAX_ARCHIVE = 512L * 1024 * 1024;
    public static final long MAX_EXPANDED = 1024L * 1024 * 1024;
    public static final long MAX_METADATA = 8L * 1024 * 1024;
    public static final long MAX_BATCH_READ = 2L * 1024 * 1024 * 1024;
    public static final long MAX_CACHE = 1024L * 1024 * 1024;
    public static final long RESERVE = 32L * 1024 * 1024;
    public static final int MAX_ENTRIES = 8192;
    public static final int MAX_ZIPS = 64;
    public static final int MAX_NODES = 1024;
    public static final int MAX_DIRECTORIES = 32;

    private static final long MAX_METADATA_ENTRY = 1024L * 1024;
    private static final long MAX_MODULE_JSON = 32768;
    private static final long MAX_CENTRAL_DIRECTORY = 8L * 1024 * 1024;
    private static final int EOCD_SIZE = 22;
    private static final int CENTRAL_HEADER_SIZE = 46;
    private static final int MAX_COMMENT = 65535;
    private static final int EOCD_SEARCH = EOCD_SIZE + MAX_COMMENT;
    private static final long EOCD_SIGNATURE = 0x06054b50L;
    private static final long CENTRAL_SIGNATURE = 0x02014b50L;
    private static final OutputStream DISCARD = new OutputStream() {
        @Override
        public void write(int value) {}

        @Override
        public void write(byte[] bytes, int offset, int length) {}
    };

    public interface Probe {
        void check() throws IOException;
    }

    private ModuleBatchLimits() {}

    /**
     * Inspects a ZIP's central directory without parsing JSON or validating
     * signatures. All META-INF and root module.json bytes are actually read.
     * Multi-disk and ZIP64 archives are unsupported; the central directory is
     * limited to 8 MiB before ZipFile is created.
     */
    public static void inspect(File file, Probe probe) throws IOException {
        if (file == null || !file.isFile()) throw new IOException("ZIP 文件不存在");
        long archiveBytes = file.length();
        if (archiveBytes < 0 || archiveBytes > MAX_ARCHIVE) {
            throw new IOException("ZIP 文件超过大小限制");
        }
        check(probe);
        preflightCentralDirectory(file, probe);

        try (ZipFile zip = new ZipFile(file)) {
            int centralCount = zip.size();
            if (centralCount < 0 || centralCount > MAX_ENTRIES) {
                throw new IOException("ZIP 条目过多");
            }

            Set<String> names = new HashSet<>();
            long nonMetadataExpanded = 0;
            long metadataExpanded = 0;
            long metadataRead = 0;
            int count = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                check(probe);
                ZipEntry entry = entries.nextElement();
                count++;
                if (count > MAX_ENTRIES) throw new IOException("ZIP 条目过多");

                String name = entry.getName();
                safeName(name);
                if (!names.add(name)) throw new IOException("ZIP 路径重复");

                long expanded = entry.getSize();
                long compressed = entry.getCompressedSize();
                if (expanded < 0 || compressed < 0) {
                    throw new IOException("ZIP 条目大小未知");
                }
                if (compressed > MAX_ARCHIVE) {
                    throw new IOException("ZIP 条目压缩大小超过限制");
                }

                boolean metadata = name.toUpperCase(Locale.ROOT).startsWith("META-INF/");
                if (entry.isDirectory()) {
                    if (expanded != 0) {
                        throw new IOException("ZIP 目录条目大小无效");
                    }
                    continue;
                }

                if (metadata) {
                    if (expanded > MAX_METADATA_ENTRY
                            || expanded > MAX_METADATA - metadataExpanded) {
                        throw new IOException("ZIP 元数据展开后超过限制");
                    }
                    metadataExpanded += expanded;
                    long remaining = MAX_METADATA - metadataRead;
                    long actual;
                    try (InputStream input = zip.getInputStream(entry)) {
                        actual = copy(
                                input,
                                DISCARD,
                                Math.min(MAX_METADATA_ENTRY, remaining),
                                probe);
                    }
                    if (actual != expanded) {
                        throw new IOException("ZIP 元数据长度不一致");
                    }
                    metadataRead += actual;
                } else {
                    if (expanded > MAX_EXPANDED - nonMetadataExpanded) {
                        throw new IOException("ZIP 展开后超过大小限制");
                    }
                    nonMetadataExpanded += expanded;
                    if ("module.json".equals(name)) {
                        if (expanded > MAX_MODULE_JSON) {
                            throw new IOException("module.json 超过大小限制");
                        }
                        long actual;
                        try (InputStream input = zip.getInputStream(entry)) {
                            actual = copy(input, DISCARD, MAX_MODULE_JSON, probe);
                        }
                        if (actual != expanded) {
                            throw new IOException("module.json 长度不一致");
                        }
                    }
                }
            }
            if (count != centralCount) throw new IOException("ZIP 中央目录不一致");
        }
    }

    /**
     * Reads only the EOCD tail before ZipFile can allocate central-directory
     * structures. This deliberately rejects ZIP64 because supported modules
     * remain below 512 MiB and do not need it.
     */
    private static void preflightCentralDirectory(File file, Probe probe)
            throws IOException {
        long fileLength = file.length();
        if (fileLength < EOCD_SIZE) throw new IOException("ZIP 缺少中央目录结束记录");

        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            int tailLength = (int) Math.min(fileLength, EOCD_SEARCH);
            long tailStart = fileLength - tailLength;
            byte[] tail = new byte[tailLength];
            input.seek(tailStart);
            input.readFully(tail);
            check(probe);

            int eocd = -1;
            for (int offset = tailLength - EOCD_SIZE; offset >= 0; offset--) {
                if (unsigned32(tail, offset) != EOCD_SIGNATURE) continue;
                int commentLength = unsigned16(tail, offset + 20);
                if (offset + EOCD_SIZE + commentLength == tailLength) {
                    eocd = offset;
                    break;
                }
            }
            if (eocd < 0) throw new IOException("ZIP 中央目录结束记录无效");

            int disk = unsigned16(tail, eocd + 4);
            int centralDisk = unsigned16(tail, eocd + 6);
            int diskEntries = unsigned16(tail, eocd + 8);
            int totalEntries = unsigned16(tail, eocd + 10);
            long centralSize = unsigned32(tail, eocd + 12);
            long centralOffset = unsigned32(tail, eocd + 16);

            if (disk != 0 || centralDisk != 0 || diskEntries != totalEntries) {
                throw new IOException("不支持多磁盘 ZIP");
            }
            if (diskEntries == 0xffff
                    || totalEntries == 0xffff
                    || centralSize == 0xffffffffL
                    || centralOffset == 0xffffffffL) {
                throw new IOException("不支持 ZIP64 数据模块");
            }
            if (totalEntries > MAX_ENTRIES) {
                throw new IOException("ZIP 条目过多");
            }
            if (centralSize > MAX_CENTRAL_DIRECTORY) {
                throw new IOException("ZIP 中央目录超过 8 MB 限制");
            }

            long eocdOffset = tailStart + eocd;
            if (centralOffset > eocdOffset
                    || centralSize > eocdOffset - centralOffset
                    || centralOffset > fileLength
                    || centralSize > fileLength - centralOffset) {
                throw new IOException("ZIP 中央目录边界无效");
            }

            long centralEnd = centralOffset + centralSize;
            // ZipFile may otherwise infer a different central offset from the EOCD position.
            if (centralEnd != eocdOffset) throw new IOException("ZIP 中央目录位置不一致");
            long cursor = centralOffset;
            int actualEntries = 0;
            byte[] header = new byte[CENTRAL_HEADER_SIZE];
            while (cursor < centralEnd) {
                check(probe);
                if (centralEnd - cursor < CENTRAL_HEADER_SIZE) {
                    throw new IOException("ZIP 中央目录记录不完整");
                }
                input.seek(cursor);
                input.readFully(header);
                if (unsigned32(header, 0) != CENTRAL_SIGNATURE) {
                    throw new IOException("ZIP 中央目录签名无效");
                }
                if (unsigned32(header, 20) == 0xffffffffL
                        || unsigned32(header, 24) == 0xffffffffL
                        || unsigned32(header, 42) == 0xffffffffL)
                    throw new IOException("不支持 ZIP64 数据模块");
                if (unsigned16(header, 34) != 0)
                    throw new IOException("不支持多磁盘 ZIP");

                long nameLength = unsigned16(header, 28);
                long extraLength = unsigned16(header, 30);
                long commentLength = unsigned16(header, 32);
                long recordLength = CENTRAL_HEADER_SIZE
                        + nameLength + extraLength + commentLength;
                if (recordLength > centralEnd - cursor) {
                    throw new IOException("ZIP 中央目录记录超出边界");
                }
                if (++actualEntries > MAX_ENTRIES) {
                    throw new IOException("ZIP 条目过多");
                }
                cursor += recordLength;
            }
            if (cursor != centralEnd || actualEntries != totalEntries) {
                throw new IOException("ZIP 中央目录条目数不一致");
            }
        }
    }

    /**
     * Copies at most {@code limit} bytes. The supplied streams remain owned by
     * the caller and are never closed by this method.
     */
    public static long copy(
            InputStream in,
            OutputStream out,
            long limit,
            Probe probe) throws IOException {
        if (in == null || out == null) throw new IOException("复制流为空");
        if (limit < 0) throw new IOException("复制上限无效");

        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        while (true) {
            check(probe);
            int read = in.read(buffer);
            if (read < 0) return total;
            if (read == 0) continue;
            if (read > limit - total) throw new IOException("复制超过大小限制");
            out.write(buffer, 0, read);
            total += read;
        }
    }

    /** Validates a portable ZIP entry path. A directory's trailing slash is allowed. */
    public static void safeName(String path) throws IOException {
        if (path == null || path.isEmpty()
                || path.startsWith("/")
                || path.indexOf('\\') >= 0
                || path.indexOf(':') >= 0
                || path.indexOf('\0') >= 0) {
            throw new IOException("无效 ZIP 路径");
        }

        int end = path.length();
        if (path.charAt(end - 1) == '/') {
            end--;
            if (end == 0 || path.charAt(end - 1) == '/') {
                throw new IOException("无效 ZIP 路径");
            }
        }

        int start = 0;
        while (start < end) {
            int slash = path.indexOf('/', start);
            int segmentEnd = slash < 0 || slash >= end ? end : slash;
            if (segmentEnd == start) throw new IOException("无效 ZIP 路径");
            String segment = path.substring(start, segmentEnd);
            if (".".equals(segment) || "..".equals(segment)) {
                throw new IOException("无效 ZIP 路径");
            }
            start = segmentEnd + 1;
        }
    }

    private static void check(Probe probe) throws IOException {
        if (probe != null) probe.check();
    }

    private static int unsigned16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) | ((bytes[offset + 1] & 0xff) << 8);
    }

    private static long unsigned32(byte[] bytes, int offset) {
        return (bytes[offset] & 0xffL)
                | ((bytes[offset + 1] & 0xffL) << 8)
                | ((bytes[offset + 2] & 0xffL) << 16)
                | ((bytes[offset + 3] & 0xffL) << 24);
    }
}
