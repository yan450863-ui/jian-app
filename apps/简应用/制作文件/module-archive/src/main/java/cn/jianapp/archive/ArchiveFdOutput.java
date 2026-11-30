// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import cn.jianapp.archive.core.ArchiveEngine;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Set;

/** Writes only through the same non-truncating, empty regular descriptor that was checked.
 * This detects several conflicts; it is not an atomic exclusion of other writers. */
final class ArchiveFdOutput extends OutputStream {
    private final ParcelFileDescriptor parcel;
    private final FileDescriptor fd;
    private final String identity;
    private final Runnable beforeWrite;
    private final MessageDigest intended = sha256();
    private long written;
    private volatile boolean closed;

    ArchiveFdOutput(ParcelFileDescriptor parcel, Set<String> sourceIdentities, Runnable beforeWrite) throws IOException {
        this.parcel = parcel;
        this.beforeWrite = beforeWrite;
        fd = parcel.getFileDescriptor();
        try {
            StructStat stat = Os.fstat(fd);
            int flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0);
            if (!OsConstants.S_ISREG(stat.st_mode) || (flags & OsConstants.O_ACCMODE) != OsConstants.O_RDWR
                    || (flags & OsConstants.O_APPEND) != 0 || stat.st_nlink != 1 || stat.st_ino == 0 || stat.st_size != 0)
                throw new IOException("目标不是可安全写入的空普通文件，已停止并保留目标");
            identity = identity(stat);
            if (sourceIdentities.contains(identity)) throw new IOException("目标与来源指向同一文件，未写入");
            if (Os.lseek(fd, 0, OsConstants.SEEK_SET) != 0) throw new IOException("目标不支持定位写入，已停止");
        } catch (ErrnoException error) {
            throw new IOException("无法确认目标文件身份和写入状态，已停止并保留目标", error);
        }
    }

    static String identity(StructStat stat) { return stat.st_dev + ":" + stat.st_ino; }

    private void unchanged() throws IOException {
        if (closed) throw new IOException("目标写入已关闭");
        try {
            StructStat stat = Os.fstat(fd);
            if (!identity.equals(identity(stat)) || stat.st_size != written || stat.st_nlink != 1
                    || Os.lseek(fd, 0, OsConstants.SEEK_CUR) != written)
                throw new IOException("目标在写入期间发生变化，已停止并保留当前内容");
        } catch (ErrnoException error) { throw new IOException("无法检查目标状态，已停止并保留当前内容", error); }
    }

    @Override public void write(int value) throws IOException { write(new byte[]{(byte) value}, 0, 1); }
    @Override public void write(byte[] bytes, int offset, int length) throws IOException {
        if (offset < 0 || length < 0 || offset > bytes.length - length) throw new IndexOutOfBoundsException();
        int end = offset + length;
        while (offset < end) {
            unchanged();
            try {
                beforeWrite.run();
                int count = Os.write(fd, bytes, offset, end - offset);
                if (count <= 0) throw new IOException("无法继续写入目标，当前输出已保留");
                intended.update(bytes, offset, count);
                written += count; offset += count;
            } catch (ErrnoException error) { throw new IOException("写入失败，当前输出已保留", error); }
        }
        unchanged();
    }

    @Override public void flush() throws IOException {
        unchanged();
        try { Os.fsync(fd); }
        catch (ErrnoException error) { throw new IOException("无法确认输出写入完成，当前输出已保留", error); }
        unchanged();
    }

    /** Local FD read-back only. Does not claim a remote provider sync or future immutability. */
    void verifyContents(ArchiveEngine.Control control) throws IOException {
        flush();
        MessageDigest actual = sha256();
        byte[] buffer = new byte[64 * 1024];
        long count = 0;
        try {
            Os.lseek(fd, 0, OsConstants.SEEK_SET);
            while (count < written) {
                if (control.isCancelled()) throw new IOException("已取消输出校验，当前输出已保留");
                int read = Os.read(fd, buffer, 0, (int) Math.min(buffer.length, written - count));
                if (read <= 0) throw new IOException("目标未能完整读回，当前输出已保留");
                actual.update(buffer, 0, read); count += read;
            }
            if (Os.read(fd, buffer, 0, 1) != 0 || !MessageDigest.isEqual(intended.digest(), actual.digest()))
                throw new IOException("目标内容校验不一致，已保留输出供检查");
        } catch (ErrnoException error) { throw new IOException("无法读回校验目标，当前输出已保留", error); }
        unchanged();
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    @Override public void close() throws IOException {
        if (!closed) { closed = true; parcel.close(); }
    }
}
