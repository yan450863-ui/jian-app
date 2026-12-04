package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** An internal navigation key, never a provider or an Android URI grant. */
final class PhoneDirectories {
    private static final Uri KEY = DocumentsContract.buildTreeDocumentUri("cn.jianapp.local-navigation", "/");
    static boolean local(FileManagerStore.Location l) { return l != null && KEY.equals(l.tree); }
    static FileManagerStore.Location locationForPhone(File file) {
        LinkedList<String> path = new LinkedList<>();
        File primary = Environment.getExternalStorageDirectory();
        for (File f = file.getAbsoluteFile(); f != null; f = f.getParentFile()) {
            path.addFirst(f.getPath());
            if (f.equals(primary)) break;
        }
        return new FileManagerStore.Location(KEY, path);
    }
    static FileManagerStore.Location phone() { return locationForPhone(Environment.getExternalStorageDirectory()); }
    static FileManagerStore.Location inPhone(FileManagerStore.Location location) {
        // Old saved locations included the ancestors above primary storage.
        int first = location.ids.indexOf(Environment.getExternalStorageDirectory().getPath());
        if (first < 0) return phone();
        return first == 0 ? location : new FileManagerStore.Location(KEY, location.ids.subList(first, location.ids.size()));
    }
    static boolean restrictedShared(Path path) {
        Path android = Environment.getExternalStorageDirectory().toPath().resolve("Android");
        return path.startsWith(android.resolve("data")) || path.startsWith(android.resolve("obb"));
    }
    static boolean publicFile(File file) throws IOException {
        Path p = file.getCanonicalFile().toPath(), base = Environment.getExternalStorageDirectory().getCanonicalFile().toPath();
        return p.startsWith(base) && !p.equals(base) && !restrictedShared(p);
    }
    static FileManagerStore.Listing list(FileManagerStore.Location location, CancellationSignal cancel) throws IOException {
        return list(location, cancel, false);
    }
    static FileManagerStore.Listing list(FileManagerStore.Location location, CancellationSignal cancel, boolean fallback) throws IOException {
        if (!IncomingSourceAccess.allFiles()) throw new IOException("请开启所有文件访问权限后再进入手机存储。");
        // A directory deleted/moved from the other pane may no longer exist. On a refresh,
        // return to the nearest existing ancestor, never treat EACCES as a missing directory.
        while (fallback && location.ids.size() > 1 && Files.notExists(new File(location.id()).toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (cancel != null) cancel.throwIfCanceled();
            location = new FileManagerStore.Location(location.tree, location.ids.subList(0, location.ids.size() - 1));
        }
        Path primary = Environment.getExternalStorageDirectory().toPath();
        Path requested = new File(location.id()).toPath();
        if (!requested.normalize().startsWith(primary)) throw new IOException("此目录不在手机存储内。");
        return listOrdinary(location, cancel);
    }
    static FileManagerStore.Listing listSystem(File directory) throws IOException {
        return listOrdinary(locationForPhone(directory), null);
    }
    private static FileManagerStore.Listing listOrdinary(FileManagerStore.Location location, CancellationSignal cancel) throws IOException {
        File dir = new File(location.id()); Path p = dir.toPath();
        if (!dir.isAbsolute() || !dir.equals(dir.getCanonicalFile())) throw new IOException("不能跟随此目录链接。");
        Map<String, FileManagerStore.Entry> entries = new LinkedHashMap<>();
        try (var children = Files.newDirectoryStream(p)) {
            for (Path child : children) {
                if (cancel != null) cancel.throwIfCanceled();
                if (entries.size() >= FileManagerStore.LIMIT) throw new IOException("目录超过 10,000 项。");
                String name = child.getFileName().toString();
                BasicFileAttributes attr;
                try { attr = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
                catch (NoSuchFileException vanished) { continue; }
                catch (AccessDeniedException denied) { attr = null; }
                String type = attr == null || attr.isDirectory() ? Document.MIME_TYPE_DIR : attr.isRegularFile() ? "application/octet-stream" : "application/x-special";
                entries.put(child.toString(), new FileManagerStore.Entry(child.toString(), name, type, 0,
                        attr != null && attr.isRegularFile() ? attr.size() : -1, attr == null ? -1 : attr.lastModifiedTime().toMillis()));
            }
        } catch (AccessDeniedException | SecurityException denied) { throw new IOException("此目录没有读取权限。"); }
        // FUSE can return an empty/partial list for these two folders without reporting EACCES.
        if (restrictedShared(p) && entries.isEmpty()) throw new IOException("系统未提供此目录的可见内容。");
        boolean writable = IncomingSourceAccess.allFiles() && dir.canWrite() && !restrictedShared(p);
        var directory = new FileManagerStore.Entry(dir.getPath(), dir.getPath(), Document.MIME_TYPE_DIR,
                writable ? Document.FLAG_DIR_SUPPORTS_CREATE : 0, -1, -1);
        return new FileManagerStore.Listing(location, List.of(dir.getPath()), directory, entries, writable);
    }
    static Uri hint(File file) {
        Path p = file.toPath().toAbsolutePath().normalize(), base = Environment.getExternalStorageDirectory().toPath();
        return p.startsWith(base) ? DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + base.relativize(p)) : null;
    }
    static void openSystem(Activity activity, Uri hint) {
        if (hint != null) {
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(hint, Document.MIME_TYPE_DIR);
            if (startSystem(activity, view)) return;
        }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        if (hint != null) picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, hint);
        if (startSystem(activity, picker)) {
            Toast.makeText(activity, hint == null ? "已打开系统文件，此路径无法直接定位" : "已请求定位，显示位置由系统决定", Toast.LENGTH_SHORT).show();
        } else ModuleRegistry.files(activity);
    }
    private static boolean startSystem(Activity a, Intent intent) {
        for (var r : a.getPackageManager().queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY)) {
            var info = r.activityInfo;
            if (info == null || !info.exported || (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0 || a.getPackageName().equals(info.packageName)) continue;
            try { a.startActivity(new Intent(intent).setClassName(info.packageName, info.name)); return true; }
            catch (android.content.ActivityNotFoundException | SecurityException unavailable) { }
        }
        return false;
    }
}
