package cn.jianapp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Data-integrity checks on synthetic files only; no user directories. */
public final class PhoneFileActionsTest {
    private static int assertions;
    private static void yes(boolean condition) { assertions++; if (!condition) throw new AssertionError(); }
    private interface Work { void run() throws Exception; }
    private static void rejects(Work work) throws Exception {
        boolean rejected = false;
        try { work.run(); } catch (IOException expected) { rejected = true; }
        yes(rejected);
    }
    public static void main(String[] args) throws Exception {
        Path base = Files.createTempDirectory(Path.of(args[0]), "phone-actions-").toRealPath();
        PhoneFileActions files = new PhoneFileActions(base, () -> { });
        files.create(base, "来源", true); files.create(base, "目标", true);
        Path source = base.resolve("来源"), target = base.resolve("目标");
        byte[] content = new byte[150321];
        new java.util.Random(42).nextBytes(content);
        Files.write(source.resolve("中文长文件名.bin"), content);
        files.copy(source.resolve("中文长文件名.bin"), target, bytes -> { });
        yes(Arrays.equals(content, Files.readAllBytes(target.resolve("中文长文件名.bin"))));
        yes(Files.exists(source.resolve("中文长文件名.bin")));
        rejects(() -> files.copy(source.resolve("中文长文件名.bin"), target, bytes -> { }));
        yes(Arrays.equals(content, Files.readAllBytes(target.resolve("中文长文件名.bin"))));
        files.rename(target.resolve("中文长文件名.bin"), "改名.bin");
        yes(Files.exists(target.resolve("改名.bin")));
        files.move(source.resolve("中文长文件名.bin"), target, "移动.bin");
        yes(Files.notExists(source.resolve("中文长文件名.bin")));
        yes(Arrays.equals(content, Files.readAllBytes(target.resolve("移动.bin"))));
        rejects(() -> files.rename(target.resolve("移动.bin"), "改名.bin"));
        files.create(source, "嵌套", true); files.create(source.resolve("嵌套"), "空文件.txt", false);
        Files.write(source.resolve("嵌套/内容.bin"), content);
        files.copy(source, target, bytes -> { });
        yes(Arrays.equals(content, Files.readAllBytes(target.resolve("来源/嵌套/内容.bin"))));
        yes(Files.size(target.resolve("来源/嵌套/空文件.txt")) == 0);
        rejects(() -> files.copy(source, source.resolve("嵌套"), bytes -> { }));
        rejects(() -> files.move(source, source.resolve("嵌套"), "循环"));
        rejects(() -> files.require(base, false));
        rejects(() -> files.require(base.getParent(), true));
        rejects(() -> files.create(base, "../逃逸", false));
        files.create(base, "Android", true); files.create(base.resolve("Android"), "data", true);
        rejects(() -> files.require(base.resolve("Android/data"), true));
        int[] ticks = {0};
        PhoneFileActions cancel = new PhoneFileActions(base, () -> { if (++ticks[0] > 8) throw new IOException("stop"); });
        rejects(() -> cancel.copy(target.resolve("移动.bin"), source, bytes -> { }));
        yes(Arrays.equals(content, Files.readAllBytes(target.resolve("移动.bin"))));
        files.delete(target.resolve("来源")); yes(Files.notExists(target.resolve("来源")));
        files.move(source, target, "整体移动");
        yes(Files.notExists(source)); yes(Files.exists(target.resolve("整体移动/嵌套/内容.bin")));
        files.delete(target); yes(Files.notExists(target));
        // Clean only this test-created restricted directory with direct known paths.
        Files.delete(base.resolve("Android/data")); Files.delete(base.resolve("Android")); Files.delete(base);
        System.out.println("PASS PhoneFileActions: " + assertions + " data-integrity/boundary assertions");
    }
}
