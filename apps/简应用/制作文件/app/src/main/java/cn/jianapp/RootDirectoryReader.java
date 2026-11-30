package cn.jianapp;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Uses the device's existing su broker. Only two fixed read operations, no shell input from a filename. */
final class RootDirectoryReader {
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor();
    private static final String PREFIX = "[ \"$(/system/bin/id -u)\" = 0 ] || exit 11\nIFS= read -r p || exit 12\n";
    private static final String LIST = PREFIX + "cd -P -- \"$p\" || exit 13\n[ -r . ] && [ -x . ] || exit 13\n"
            + "for f in .[!.]* ..?* *; do if [ -L \"$f\" ]; then t=l; elif [ -d \"$f\" ]; then t=d; elif [ -f \"$f\" ]; then t=f; else [ -e \"$f\" ] || continue; t=s; fi; printf '%s%s\\000' \"$t\" \"$f\"; done";
    private static final String PREVIEW = PREFIX + "[ -f \"$p\" ] && [ ! -L \"$p\" ] || exit 13\nexec /system/bin/head -c 16385 \"$p\"";

    static byte[] inspect(String path, boolean preview) throws IOException {
        if (!path.startsWith("/") || path.indexOf('\n') >= 0 || path.indexOf('\0') >= 0 || path.length() > 4096)
            throw new IOException("路径不受支持。");
        if (preview && (special(path, "/dev") || special(path, "/proc") || special(path, "/sys")))
            throw new IOException("设备和内核接口不提供文件预览。");
        Process process;
        try { process = new ProcessBuilder("su", "-c", preview ? PREVIEW : LIST).redirectError(new File("/dev/null")).start(); }
        catch (IOException | SecurityException noSu) { throw new IOException("没有可用的 Root 管理器。未 Root 手机请使用手机存储或文件夹授权。"); }
        ScheduledFuture<?> timeout = TIMER.schedule(process::destroyForcibly, 40, TimeUnit.SECONDS);
        try (InputStream out = process.getInputStream()) {
            try (OutputStream input = process.getOutputStream()) { input.write((path + "\n").getBytes(StandardCharsets.UTF_8)); }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] block = new byte[8192]; int n;
            while ((n = out.read(block)) != -1) {
                if (bytes.size() + n > (preview ? 16385 : 2 * 1024 * 1024)) throw new IOException("目录过大，无法完整列出。");
                bytes.write(block, 0, n);
            }
            int exit = process.waitFor();
            if (exit != 0) throw new IOException(exit == 13 ? "此目录或文件无法读取。" : "未获得 Root 授权或请求已超时，请在设备的 Root 管理器中检查。");
            return bytes.toByteArray();
        } catch (InterruptedException stop) { Thread.currentThread().interrupt(); throw new IOException("读取已停止。"); }
        finally { timeout.cancel(false); process.destroyForcibly(); }
    }
    private static boolean special(String path, String prefix) { return path.equals(prefix) || path.startsWith(prefix + "/"); }
}
