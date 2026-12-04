package cn.jianapp;

import android.app.Activity;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Moves a regular file entirely inside user-authorized primary shared storage. */
final class PhoneFileMove implements IncomingTransfer.MoveFiles {
    private final File source, target, folder;
    private final StructStat original;
    private StructStat written;

    PhoneFileMove(File source, File folder) throws Exception {
        this.source = source;
        this.folder = folder;
        requireFolder(folder);
        if (!source.equals(source.getCanonicalFile()) || !PhoneDirectories.publicFile(source))
            throw new IOException("来源不在可移动的手机存储内。");
        original = Os.lstat(source.getPath());
        if (!OsConstants.S_ISREG(original.st_mode) || !source.getParentFile().canWrite())
            throw new IOException("来源不是可移动的普通文件，或原目录不可写。");
        target = new File(folder, source.getName());
        if (source.equals(target)) throw new IOException("来源和目标是同一个目录。");
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) throw new IOException("目标已有同名项。");
    }

    static void requireFolder(File folder) throws IOException {
        if (!IncomingSourceAccess.allFiles()) throw new IOException("请开启所有文件访问权限。");
        File primary = Environment.getExternalStorageDirectory();
        if (!folder.equals(folder.getCanonicalFile()) || !folder.equals(primary) && !PhoneDirectories.publicFile(folder))
            throw new IOException("请选择手机存储中的普通文件夹。");
        if (!folder.isDirectory() || !folder.canWrite()) throw new IOException("目标文件夹不可写。");
    }

    @Override public boolean sameFile() { return source.equals(target); }
    @Override public long expectedSourceLength() { return original.st_size; }
    @Override public InputStream source() throws Exception {
        validateSource();
        return openRead(source, original);
    }
    @Override public OutputStream freshTarget() throws Exception {
        requireFolder(folder);
        ParcelFileDescriptor fd = open(target, OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_EXCL);
        try { written = Os.fstat(fd.getFileDescriptor()); }
        catch (Exception failure) { fd.close(); throw failure; }
        return new ParcelFileDescriptor.AutoCloseOutputStream(fd) {
            @Override public void close() throws IOException {
                try { fd.getFileDescriptor().sync(); }
                finally { super.close(); }
            }
        };
    }
    @Override public InputStream target() throws Exception {
        requireFolder(folder);
        return openRead(target, written);
    }
    private static ParcelFileDescriptor open(File file, int flags) throws Exception {
        var raw = Os.open(file.getPath(), flags | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0666);
        try { return ParcelFileDescriptor.dup(raw); }
        finally { Os.close(raw); }
    }
    private static InputStream openRead(File file, StructStat expected) throws Exception {
        ParcelFileDescriptor fd = open(file, OsConstants.O_RDONLY | OsConstants.O_NONBLOCK);
        try {
            if (!IncomingSourceAccess.same(expected, Os.fstat(fd.getFileDescriptor()))) throw new IOException("文件已改变。");
            return new ParcelFileDescriptor.AutoCloseInputStream(fd);
        } catch (Exception failure) { fd.close(); throw failure; }
    }
    @Override public void validateSource() throws Exception {
        if (!IncomingSourceAccess.allFiles() || !source.equals(source.getCanonicalFile())) throw new IOException("来源权限已改变。");
        StructStat now = Os.lstat(source.getPath());
        if (!IncomingSourceAccess.same(original, now) || original.st_size != now.st_size
                || original.st_mtime != now.st_mtime || original.st_ctime != now.st_ctime)
            throw new IOException("来源文件已改变。");
    }
    @Override public void deleteSource() throws Exception {
        validateSource();
        requireFolder(folder);
        if (!IncomingSourceAccess.same(written, Os.lstat(target.getPath()))) throw new IOException("目标文件已改变。");
        Files.delete(source.toPath());
    }
    @Override public boolean sourceAbsent() { return Files.notExists(source.toPath(), LinkOption.NOFOLLOW_LINKS); }

    static void chooseFolder(Activity activity, android.content.Context theme, Executor reader, File folder, Consumer<File> selected) {
        reader.execute(() -> {
            try {
                var listing = PhoneDirectories.list(PhoneDirectories.locationForPhone(folder), null);
                var options = new ArrayList<File>();
                File primary = Environment.getExternalStorageDirectory();
                boolean hasParent = !folder.equals(primary);
                if (hasParent) options.add(folder.getParentFile());
                listing.entries.stream().filter(FileManagerStore.Entry::directory)
                        .map(item -> new File(item.id)).filter(file -> !PhoneDirectories.restrictedShared(file.toPath()))
                        .sorted(java.util.Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER)).forEach(options::add);
                String[] labels = new String[options.size()];
                for (int i = 0; i < labels.length; i++) labels[i] = i == 0 && hasParent ? "上一级" : FileManagerStore.label(options.get(i).getName());
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    new MaterialAlertDialogBuilder(theme).setTitle(FileManagerStore.label(folder.getPath()))
                            .setItems(labels, (dialog, index) -> chooseFolder(activity, theme, reader, options.get(index), selected))
                            .setNegativeButton("取消", null).setPositiveButton("选择此文件夹", (dialog, which) -> selected.accept(folder)).show();
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) ToolUi.error(activity, "无法打开此目标目录，请检查存储权限。");
                });
            }
        });
    }
}
