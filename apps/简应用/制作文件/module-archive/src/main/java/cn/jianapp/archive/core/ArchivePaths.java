// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive.core;

import static cn.jianapp.archive.core.ArchiveEngine.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.Normalizer;
import java.util.*;

final class ArchivePaths {
    static void check(Control c) throws ArchiveException {
        if (c == null) throw fail(ErrorCode.INVALID_INPUT, "缺少任务控制器。");
        if (c.isCancelled()) throw fail(ErrorCode.CANCELLED, "已取消归档操作。");
    }
    static ArchiveException fail(ErrorCode code, String message) { return new ArchiveException(code, message); }

    static Path workspace(Control c) throws IOException {
        check(c);
        Path root = c.workspace.toPath().toAbsolutePath().normalize();
        if (Files.isSymbolicLink(root)) throw fail(ErrorCode.UNSAFE_PATH, "任务工作区不能是符号链接。");
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw fail(ErrorCode.INVALID_INPUT, "任务私有工作区不存在。");
        // Android may expose a private directory through a platform-owned /data/user/0 alias.
        // The caller-supplied workspace is the trust anchor; links beneath it remain forbidden.
        return root.toRealPath();
    }
    static Path controlled(File file, Control c) throws IOException {
        if (file == null) throw fail(ErrorCode.INVALID_INPUT, "没有提供文件路径。");
        Path root = workspace(c), path = file.toPath().toAbsolutePath().normalize();
        Path suppliedRoot = c.workspace.toPath().toAbsolutePath().normalize();
        if (path.startsWith(suppliedRoot)) path = root.resolve(suppliedRoot.relativize(path));
        if (path.equals(root) || !path.startsWith(root)) throw fail(ErrorCode.UNSAFE_PATH, "文件必须位于本次任务私有工作区内。");
        noLinks(root, path);
        return path;
    }
    private static void noLinks(Path root, Path path) throws IOException {
        Path walk = root;
        for (Path part : root.relativize(path)) {
            walk = walk.resolve(part);
            if (Files.isSymbolicLink(walk)) throw fail(ErrorCode.UNSAFE_PATH, "任务文件路径包含符号链接。");
        }
    }
    static Path newOutput(File file, Control c) throws IOException {
        Path path = controlled(file, c);
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw fail(ErrorCode.OUTPUT_EXISTS, "输出已存在，请选择新名称。");
        if (!Files.isDirectory(path.getParent(), LinkOption.NOFOLLOW_LINKS)) throw fail(ErrorCode.INVALID_INPUT, "输出父目录不存在。");
        return path;
    }
    static Stamp regular(File file, Control c, boolean archive) throws IOException {
        Path path = controlled(file, c);
        BasicFileAttributes attr = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attr.isRegularFile()) throw fail(ErrorCode.UNSAFE_PATH, "只接受普通文件，不接受链接或特殊文件。");
        if (archive && (attr.size() <= 0 || attr.size() > c.limits.maxArchiveBytes)) throw fail(ErrorCode.LIMIT_EXCEEDED, "归档为空或超过压缩输入预算。");
        return new Stamp(path, attr);
    }
    static final class Stamp {
        final Path path; final long size, modified; final Object key;
        Stamp(Path path, BasicFileAttributes a) { this.path = path; size = a.size(); modified = a.lastModifiedTime().toMillis(); key = a.fileKey(); }
        void verify(Control c) throws IOException {
            check(c); controlled(path.toFile(), c);
            BasicFileAttributes a = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!a.isRegularFile() || a.size() != size || a.lastModifiedTime().toMillis() != modified
                    || (key != null && !key.equals(a.fileKey()))) throw fail(ErrorCode.SOURCE_CHANGED, "处理期间来源文件发生变化，请重新选择。");
        }
    }
    static String name(String raw, boolean directory, Control c) throws ArchiveException {
        check(c);
        if (raw == null || raw.isEmpty() || raw.length() > 4096) throw fail(ErrorCode.UNSAFE_PATH, "条目名为空或过长。");
        if (directory && raw.endsWith("/")) raw = raw.substring(0, raw.length() - 1);
        if (raw.isEmpty() || raw.startsWith("/") || raw.indexOf('\\') >= 0) throw fail(ErrorCode.UNSAFE_PATH, "归档包含绝对路径或反斜线路径。");
        String[] parts = raw.split("/", -1);
        if (parts.length > c.limits.maxDepth) throw fail(ErrorCode.LIMIT_EXCEEDED, "目录深度超过本次任务预算。");
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")) throw fail(ErrorCode.UNSAFE_PATH, "归档包含路径穿越或目标不安全的名称。");
            for (int i = 0; i < part.length();) {
                int cp = part.codePointAt(i); i += Character.charCount(cp);
                if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT || Character.getType(cp) == Character.SURROGATE
                        || ":*?\"<>|".indexOf(cp) >= 0) throw fail(ErrorCode.UNSAFE_PATH, "归档条目名包含非法或控制字符。");
            }
            String stem = part.split("\\.", 2)[0].toUpperCase(Locale.ROOT);
            if (stem.matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]")) throw fail(ErrorCode.UNSAFE_PATH, "归档包含保留设备名称。");
        }
        return raw;
    }
    static final class Names {
        final Control c;
        final Map<String, String> spelling = new HashMap<>();
        final Map<String, Boolean> dirs = new HashMap<>();
        final Set<String> explicit = new HashSet<>();
        long declared, metadata; boolean unknown;
        final List<Entry> entries = new ArrayList<>();
        Names(Control c) { this.c = c; }
        String add(String raw, boolean dir, long size, boolean encrypted) throws IOException {
            String n = name(raw, dir, c);
            if (entries.size() >= c.limits.maxEntries) throw fail(ErrorCode.LIMIT_EXCEEDED, "归档条目数超过预算。");
            if (size < -1 || dir && size > 0) throw fail(ErrorCode.INVALID_INPUT, "归档目录大小或条目大小无效。");
            if (size > c.limits.maxEntryBytes) throw fail(ErrorCode.LIMIT_EXCEEDED, "单个条目展开大小超过预算。");
            if (size == -1) unknown = true;
            else if (!dir) { if (size > c.limits.maxExpandedBytes - declared) throw fail(ErrorCode.LIMIT_EXCEEDED, "归档展开总量超过预算。"); declared += size; }
            metadata += (long)n.length() * 2 + 96;
            if (metadata > c.limits.maxMetadataBytes) throw fail(ErrorCode.LIMIT_EXCEEDED, "归档目录元数据超过预算。");
            String[] segments = n.split("/"); String path = "";
            for (int i = 0; i < segments.length; i++) {
                path += (i == 0 ? "" : "/") + segments[i];
                boolean last = i == segments.length - 1, isDir = !last || dir;
                String key = Normalizer.normalize(path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
                String old = spelling.putIfAbsent(key, path);
                Boolean wasDir = dirs.putIfAbsent(key, isDir);
                if (old != null && !old.equals(path) || wasDir != null && wasDir != isDir || last && !explicit.add(key))
                    throw fail(ErrorCode.DUPLICATE_ENTRY, "归档包含重复名称、大小写冲突或文件与目录冲突。");
                if (dirs.size() > c.limits.maxEntries) throw fail(ErrorCode.LIMIT_EXCEEDED, "包含隐式目录后的条目数超过预算。");
            }
            entries.add(new Entry(n, dir, size, encrypted));
            return n;
        }
        long total() { return unknown ? -1 : declared; }
    }

    /** Removes only paths registered as created by this operation; never walks an arbitrary tree. */
    static void cleanup(List<Path> created, Throwable failure) {
        for (int i = created.size() - 1; i >= 0; i--) try { Files.deleteIfExists(created.get(i)); }
        catch (IOException e) { failure.addSuppressed(e); }
    }
}
