package cn.jianapp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Ordinary primary-storage operations. No shell, provider grants, or permission bypass. */
final class PhoneFileActions {
    interface Check { void run() throws IOException; }
    interface Progress { void update(long bytes); }
    private final Path root;
    private final Check check;

    PhoneFileActions(Path root, Check check) throws IOException {
        this.root = root.toRealPath();
        this.check = check;
    }

    Path require(Path path, boolean allowRoot) throws IOException {
        check.run();
        Path absolute = path.toAbsolutePath().normalize();
        if (!absolute.startsWith(root) || !allowRoot && absolute.equals(root)
                || absolute.startsWith(root.resolve("Android/data"))
                || absolute.startsWith(root.resolve("Android/obb")))
            throw new IOException("此操作仅限已授权的手机存储普通目录。");
        if (!absolute.equals(path.toAbsolutePath()) || !absolute.equals(absolute.toRealPath()))
            throw new IOException("不能操作目录链接或异常路径。");
        return absolute;
    }

    static String name(String value) throws IOException {
        if (value == null || value.isEmpty() || value.codePoints().allMatch(Character::isWhitespace) || value.equals(".") || value.equals("..")
                || value.length() > 255 || value.indexOf('/') >= 0 || value.indexOf('\\') >= 0
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || c >= 0x202a && c <= 0x202e
                        || c >= 0x2066 && c <= 0x2069))
            throw new IOException("请输入有效名称，不含路径分隔符或控制字符。");
        return value;
    }

    private Path destination(Path folder, String value) throws IOException {
        Path parent = require(folder, true);
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) throw new IOException("目标不是文件夹。");
        Path target = parent.resolve(name(value));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("目标已有同名项，未覆盖。");
        return target;
    }

    void create(Path folder, String value, boolean directory) throws IOException {
        Path target = destination(folder, value);
        if (directory) Files.createDirectory(target);
        else try (OutputStream ignored = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) { }
    }

    void rename(Path source, String value) throws IOException {
        Path from = require(source, false);
        if (from.getFileName().toString().equals(name(value))) return;
        move(from, from.getParent(), value);
    }

    private static final class Node {
        final Path path;
        final BasicFileAttributes attributes;
        Node(Path path, BasicFileAttributes attributes) { this.path = path; this.attributes = attributes; }
        void verify() throws IOException {
            BasicFileAttributes now = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (now.isSymbolicLink() || attributes.isDirectory() != now.isDirectory()
                    || !Objects.equals(attributes.fileKey(), now.fileKey())
                    || attributes.size() != now.size() || !attributes.lastModifiedTime().equals(now.lastModifiedTime()))
                throw new IOException("来源已改变，请刷新后重新操作。");
        }
    }

    private List<Node> tree(Path source) throws IOException {
        Path from = require(source, false);
        List<Node> nodes = new ArrayList<>();
        Files.walkFileTree(from, new SimpleFileVisitor<Path>() {
            private FileVisitResult add(Path path, BasicFileAttributes attrs) throws IOException {
                require(path, false);
                if (nodes.size() >= 10000 || from.relativize(path).getNameCount() > 64)
                    throw new IOException("目录过大或层级过深，请分批操作。");
                if (!attrs.isDirectory() && !attrs.isRegularFile()) throw new IOException("不支持链接或特殊文件。");
                nodes.add(new Node(path, attrs));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException { return add(path, attrs); }
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException { return add(path, attrs); }
            @Override public FileVisitResult visitFileFailed(Path path, IOException failure) throws IOException { throw failure; }
        });
        return nodes;
    }

    void move(Path source, Path folder, String value) throws IOException {
        Path from = require(source, false), target = destination(folder, value);
        if (target.startsWith(from)) throw new IOException("不能移动到自身或其子目录。");
        List<Node> nodes = tree(from);
        for (Node node : nodes) { check.run(); node.verify(); }
        // Default Files.move has no REPLACE_EXISTING: conflicts fail and the source remains.
        // Both paths are on primary storage; a cross-filesystem failure is surfaced, never copy/delete fallback.
        Files.move(from, target);
    }

    void copy(Path source, Path folder, Progress progress) throws Exception {
        Path from = require(source, false), target = destination(folder, from.getFileName().toString());
        if (target.startsWith(from)) throw new IOException("不能复制到自身或其子目录。");
        List<Node> nodes = tree(from);
        long bytes = 0;
        byte[] buffer = new byte[65536];
        for (Node node : nodes) {
            check.run(); require(node.path, false); node.verify();
            Path to = target.resolve(from.relativize(node.path));
            require(to.getParent(), true);
            if (node.attributes.isDirectory()) { Files.createDirectory(to); continue; }
            MessageDigest written = MessageDigest.getInstance("SHA-256");
            long count = 0;
            try (InputStream input = Files.newInputStream(node.path, LinkOption.NOFOLLOW_LINKS);
                 OutputStream output = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW,
                         StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                int n;
                while ((n = input.read(buffer)) != -1) {
                    check.run(); output.write(buffer, 0, n); written.update(buffer, 0, n);
                    count += n; bytes += n; progress.update(bytes);
                }
            }
            node.verify();
            MessageDigest verified = MessageDigest.getInstance("SHA-256");
            long read = 0;
            require(to, false);
            try (InputStream input = Files.newInputStream(to, LinkOption.NOFOLLOW_LINKS)) {
                int n;
                while ((n = input.read(buffer)) != -1) { check.run(); verified.update(buffer, 0, n); read += n; }
            }
            if (count != node.attributes.size() || count != read || !MessageDigest.isEqual(written.digest(), verified.digest()))
                throw new IOException("目标校验失败；原文件保留，请检查目标目录。");
        }
        for (Node node : nodes) node.verify();
    }

    void delete(Path source) throws IOException {
        List<Node> nodes = tree(source);
        for (Node node : nodes) { check.run(); node.verify(); }
        for (int i = nodes.size() - 1; i >= 0; i--) {
            Node node = nodes.get(i);
            require(node.path, false);
            // Child deletion changes a parent's size/mtime. Recheck directory identity instead.
            if (node.attributes.isDirectory()) {
                BasicFileAttributes now = Files.readAttributes(node.path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!now.isDirectory() || !Objects.equals(node.attributes.fileKey(), now.fileKey()))
                    throw new IOException("目录身份已改变，删除已停止。");
            } else node.verify();
            Files.delete(node.path); // A new or unenumerated child prevents deleting its parent.
        }
    }
}
