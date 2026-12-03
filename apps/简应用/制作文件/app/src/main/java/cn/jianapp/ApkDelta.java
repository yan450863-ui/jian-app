package cn.jianapp;

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Streaming reader for BSDIFF40. Base and target files are never modified in place. */
final class ApkDelta {
    private static final byte[] MAGIC = "BSDIFF40".getBytes(StandardCharsets.US_ASCII);
    private static final int BUFFER = 64 * 1024;

    private ApkDelta() { }

    static void apply(File base, File patch, File target, long expectedSize) throws IOException {
        try (RandomAccessFile header = new RandomAccessFile(patch, "r")) {
            byte[] magic = new byte[8];
            header.readFully(magic);
            long controlLength = offset(header), diffLength = offset(header), size = offset(header);
            long available = header.length() - 32;
            if (!Arrays.equals(magic, MAGIC) || size != expectedSize || size <= 0 || controlLength <= 0
                    || diffLength <= 0 || controlLength >= available || diffLength >= available - controlLength) {
                throw new IOException("补丁头或目标大小不匹配。");
            }
            try (InputStream control = block(patch, 32, controlLength);
                 InputStream diff = block(patch, 32 + controlLength, diffLength);
                 InputStream extra = block(patch, 32 + controlLength + diffLength, available - controlLength - diffLength);
                 RandomAccessFile old = new RandomAccessFile(base, "r");
                 OutputStream output = new BufferedOutputStream(new FileOutputStream(target))) {
                write(control, diff, extra, old, output, size);
            }
        }
    }

    private static void write(InputStream control, InputStream diff, InputStream extra, RandomAccessFile old,
                              OutputStream output, long size) throws IOException {
        long written = 0, oldPosition = 0, commands = 0, oldLength = old.length();
        byte[] data = new byte[BUFFER], previous = new byte[BUFFER], encoded = new byte[8];
        while (written < size) {
            checkInterrupted();
            long add = offset(control, encoded), copy = offset(control, encoded), seek = offset(control, encoded);
            // BSDIFF40 permits seek-only triples. Bound the total to reject non-progressing streams.
            if (++commands > size + 1 || add < 0 || copy < 0 || add > size - written || copy > size - written - add
                    || seek < -2L * (oldLength + size) || seek > 2L * (oldLength + size)) {
                throw new IOException("补丁指令超出限制。");
            }
            for (long left = add; left > 0;) {
                checkInterrupted();
                int count = (int) Math.min(left, BUFFER);
                readFully(diff, data, count);
                long first = Math.max(oldPosition, 0), end = Math.min(oldPosition + count, oldLength);
                if (first < end) {
                    int valid = (int) (end - first), start = (int) (first - oldPosition);
                    old.seek(first);
                    old.readFully(previous, 0, valid);
                    for (int i = 0; i < valid; i++) data[start + i] += previous[i];
                }
                output.write(data, 0, count);
                oldPosition += count;
                left -= count;
            }
            for (long left = copy; left > 0;) {
                checkInterrupted();
                int count = (int) Math.min(left, BUFFER);
                readFully(extra, data, count);
                output.write(data, 0, count);
                left -= count;
            }
            written += add + copy;
            oldPosition += seek;
            if (oldPosition < -2L * (oldLength + size) || oldPosition > 2L * (oldLength + size)) {
                throw new IOException("补丁读取位置无效。");
            }
        }
        if (control.read() != -1 || diff.read() != -1 || extra.read() != -1) throw new IOException("补丁含有多余数据。");
    }

    private static InputStream block(File file, long start, long length) throws IOException {
        RandomAccessFile input = new RandomAccessFile(file, "r");
        try {
            input.seek(start);
            return new BZip2CompressorInputStream(new java.io.BufferedInputStream(new InputStream() {
                private long remaining = length;
                @Override public int read() throws IOException {
                    if (remaining == 0) return -1;
                    int value = input.read();
                    if (value != -1) remaining--;
                    return value;
                }
                @Override public int read(byte[] buffer, int offset, int count) throws IOException {
                    if (count == 0) return 0;
                    if (remaining == 0) return -1;
                    int n = input.read(buffer, offset, (int) Math.min(count, remaining));
                    if (n > 0) remaining -= n;
                    return n;
                }
                @Override public void close() throws IOException { input.close(); }
            }));
        } catch (IOException | RuntimeException failure) {
            input.close();
            throw failure;
        }
    }

    private static void readFully(InputStream stream, byte[] bytes, int count) throws IOException {
        int start = 0;
        while (start < count) {
            int read = stream.read(bytes, start, count - start);
            if (read < 0) throw new EOFException("补丁数据不完整。");
            start += read;
        }
    }

    private static long offset(RandomAccessFile file) throws IOException {
        byte[] bytes = new byte[8];
        file.readFully(bytes);
        return signedMagnitude(bytes);
    }

    private static long offset(InputStream stream, byte[] bytes) throws IOException {
        readFully(stream, bytes, 8);
        return signedMagnitude(bytes);
    }

    private static long signedMagnitude(byte[] bytes) {
        long value = bytes[7] & 0x7f;
        for (int i = 6; i >= 0; i--) value = (value << 8) | (bytes[i] & 0xff);
        return bytes[7] < 0 ? -value : value;
    }

    static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("更新已取消。");
    }
}
