package cn.jianapp;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

/** Shizuku bridge for listing direct children. It accepts no commands and exposes no file contents. */
public final class StorageShizuku extends Binder {
    private static final String DESCRIPTOR = "cn.jianapp.StorageShizuku";
    private static final int LIST = IBinder.FIRST_CALL_TRANSACTION;
    private static final int LIST_AS_ADB = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int ADB_UID = 2000;
    private static final int MAX_ROWS = 10_000;
    private static final int MAX_CHARS = 160_000;
    private final int hostUid;

    // Constructed by Shizuku's UserService loader outside the application process.
    public StorageShizuku(Context context) {
        attachInterface(null, DESCRIPTOR);
        hostUid = context.getApplicationInfo().uid;
    }

    static boolean connected() {
        try { return Shizuku.pingBinder() && Shizuku.getVersion() >= 13 && (Shizuku.getUid() == 2000 || Shizuku.getUid() == 0); }
        catch (IllegalStateException | SecurityException unavailable) { return false; }
    }

    static boolean authorized() {
        return authorized(false);
    }

    static boolean adbConnected() {
        try { return connected() && Shizuku.getUid() == ADB_UID; }
        catch (IllegalStateException | SecurityException unavailable) { return false; }
    }

    static boolean authorized(boolean adbOnly) {
        try { return (adbOnly ? adbConnected() : connected()) && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (IllegalStateException | SecurityException unavailable) { return false; }
    }

    static String[] list(Context app, File dir, boolean adbOnly) throws IOException {
        if (!authorized(adbOnly)) throw new IOException("Shizuku 未连接或授权已失效。");
        var args = new Shizuku.UserServiceArgs(new ComponentName(app, StorageShizuku.class))
                .processNameSuffix("directory").daemon(false).version(2);
        CompletableFuture<IBinder> ready = new CompletableFuture<>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) { ready.complete(binder); }
            @Override public void onServiceDisconnected(ComponentName name) {
                ready.completeExceptionally(new IOException("Shizuku 目录服务已断开。"));
            }
        };
        try {
            Shizuku.bindUserService(args, connection);
            IBinder binder = ready.get(8, TimeUnit.SECONDS);
            Parcel query = Parcel.obtain(), response = Parcel.obtain();
            try {
                query.writeInterfaceToken(DESCRIPTOR);
                query.writeString(dir.getPath());
                if (!binder.transact(adbOnly ? LIST_AS_ADB : LIST, query, response, 0)) throw new IOException("Shizuku 目录服务不可用。");
                response.readException();
                String error = response.readString();
                if (error != null) throw new IOException(error);
                String[] entries = response.createStringArray();
                if (entries == null) throw new IOException("Shizuku 未返回目录结果。");
                return entries;
            } finally { response.recycle(); query.recycle(); }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("读取已停止。", stopped);
        } catch (RemoteException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException failure) {
            throw new IOException("Shizuku 目录服务未响应或权限已变更。", failure);
        } finally {
            try { Shizuku.unbindUserService(args, connection, true); }
            catch (RuntimeException stopped) { /* Shizuku may have disconnected already. */ }
        }
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == 16777115) { // Shizuku UserService destroy transaction.
            if (Binder.getCallingUid() == Process.myUid()) System.exit(0);
            return true;
        }
        if (code != LIST && code != LIST_AS_ADB) return super.onTransact(code, data, reply, flags);
        data.enforceInterface(DESCRIPTOR);
        // Only the installed host UID can call the bridge, even if a binder is accidentally shared.
        requireHostCaller();
        if (code == LIST_AS_ADB && Process.myUid() != ADB_UID) throw new SecurityException("ADB shell required");
        String path = data.readString();
        String error = null;
        var entries = new ArrayList<String>();
        try {
            File folder = new File(path == null ? "" : path);
            if (!folder.isAbsolute() || path.length() > 4096 || !folder.equals(folder.getCanonicalFile()))
                throw new IOException("此路径不可用，目录链接不会被自动跟随。");
            int chars = 0;
            try (var children = Files.newDirectoryStream(folder.toPath())) {
                for (var child : children) {
                    String name = child.getFileName().toString();
                    chars += name.length() + 4;
                    if (entries.size() >= MAX_ROWS || chars > MAX_CHARS) throw new IOException("目录过大，无法完整显示。");
                    char kind = Files.isSymbolicLink(child) ? 'l' : Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS) ? 'd'
                            : Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS) ? 'f' : 's';
                    entries.add(kind + name);
                }
            }
        } catch (java.nio.file.AccessDeniedException | SecurityException denied) {
            error = "系统拒绝 Shizuku 读取这个目录。";
        } catch (IOException failure) {
            error = failure.getClass() == IOException.class ? failure.getMessage() : "Shizuku 无法读取这个目录。";
        }
        reply.writeNoException();
        reply.writeString(error);
        if (error == null) reply.writeStringArray(entries.toArray(new String[0]));
        return true;
    }

    private void requireHostCaller() {
        if (Binder.getCallingUid() != hostUid) throw new SecurityException("Host UID required");
    }

}
