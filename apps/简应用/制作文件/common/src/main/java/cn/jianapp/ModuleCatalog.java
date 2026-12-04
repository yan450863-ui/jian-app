// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable host module directory. Describes integration, not installation or authorization. */
public final class ModuleCatalog {
    public enum Packaging { BUILT_IN, SIGNED_RESOURCE_PACK }

    public static final class Definition {
        public final String id, title, detail, iconKey, entryActivity;
        public final Packaging packaging;
        public final List<String> capabilityIds;
        /** One of these packs must be installed; an empty list has no resource-pack dependency. */
        public final List<String> anyResourcePack;
        /** Runtime lock domain; built-in UI may still use a separately installed engine. */
        public final String leaseModule;
        private final List<String> activityNames;
        private final String activityPrefix;

        private Definition(String id, String title, String detail, String iconKey, String entry,
                           Packaging packaging, List<String> capabilities, List<String> packs,
                           String lease, List<String> activities, String prefix) {
            this.id = id; this.title = title; this.detail = detail; this.iconKey = iconKey;
            this.entryActivity = entry; this.packaging = packaging;
            this.capabilityIds = immutable(capabilities);
            this.anyResourcePack = immutable(packs);
            this.leaseModule = lease;
            this.activityNames = immutable(activities);
            this.activityPrefix = prefix;
        }
    }

    private static final Map<String, Definition> MODULES;
    private static final Map<String, Definition> CAPABILITIES;
    private static final List<String> RESOURCE_PACKS;
    static {
        Map<String, Definition> modules = new LinkedHashMap<>();
        add(modules, pack("documents", "文档编辑", "多文档标签 · 标题目录 · 本地编辑", "edit",
                "cn.jianapp.MarkdownActivity", Arrays.asList("document.edit"), null));
        add(modules, pack("apk", "导出安装包", "备份手机已安装的 APK / APKS", "package",
                "cn.jianapp.ExportApkActivity", Arrays.asList("apk.open", "apk.export"), null));
        add(modules, pack("video", "视频转 MP4", "离线合并本地 M3U8 视频", "video",
                "cn.jianapp.M3u8Activity", Collections.emptyList(), null));
        add(modules, pack("bili", "B 站下载", "扫码登录 · 视频下载 · 需要联网", "download",
                "cn.jianapp.BiliActivity", Arrays.asList("bili.open"), null));
        add(modules, pack("cloudshare", "网盘解析", "夸克 · UC · 迅雷 · 139 · 123 · 115", "link",
                "cn.jianapp.CloudShareActivity", Collections.emptyList(), null));
        add(modules, pack("pdf", "Word 转 PDF", "离线转换 DOC / DOCX 文档", "pdf",
                "cn.jianapp.MainActivity", Arrays.asList("pdf.open", "document.pdf"), null));
        add(modules, new Definition("player", "播放器", "简播放 · 比例缩放 · 长按倍速", "player",
                "cn.jianapp.PlayerEntryActivity", Packaging.SIGNED_RESOURCE_PACK,
                Arrays.asList("media.play"), Arrays.asList("player"), "player",
                Arrays.asList("cn.jianapp.PlayerEntryActivity", "cn.jianapp.PlayerActivity", "cn.jianapp.SettingsActivity"),
                "com.simpleplayer.app."));
        add(modules, builtIn("downloader", "下载器", "后台下载与任务管理", "download",
                "cn.jianapp.DownloaderActivity", Arrays.asList("download.http", "download.public.attachment")));
        add(modules, builtIn("viewer", "文件查看", "查看文件与选择处理方式", "preview",
                "cn.jianapp.FileWorkspaceActivity", Arrays.asList("file.view")));
        add(modules, builtIn("files", "文件管理器", "已授权目录与双窗文件管理", "folder",
                "cn.jianapp.DeviceDirectoryActivity", Arrays.asList("files.open")));
        add(modules, builtIn("archive", "压缩与解压", "归档浏览、创建与提取", "package",
                "cn.jianapp.ArchiveActivity", Arrays.asList("archive.create", "archive.extract")));
        add(modules, new Definition("converter", "视频转换", "后台媒体转换", "video",
                "cn.jianapp.VideoConvertActivity", Packaging.BUILT_IN,
                Arrays.asList("video.convert"), Arrays.asList("video", "bili"), "video",
                Collections.emptyList(), null));
        Map<String, Definition> capabilities = new LinkedHashMap<>();
        List<String> packs = new ArrayList<>();
        for (Definition module : modules.values()) {
            if (module.packaging == Packaging.SIGNED_RESOURCE_PACK) packs.add(module.id);
            for (String capability : module.capabilityIds) {
                if (capabilities.put(capability, module) != null) throw new IllegalStateException("Duplicate capability owner");
            }
        }
        for (Definition module : modules.values()) {
            for (String dependency : module.anyResourcePack) {
                if (!packs.contains(dependency)) throw new IllegalStateException("Unknown resource dependency");
            }
        }
        MODULES = Collections.unmodifiableMap(modules);
        CAPABILITIES = Collections.unmodifiableMap(capabilities);
        RESOURCE_PACKS = Collections.unmodifiableList(packs);
    }

    private ModuleCatalog() {}
    private static List<String> immutable(List<String> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }
    private static void add(Map<String, Definition> modules, Definition definition) {
        if (modules.put(definition.id, definition) != null) throw new IllegalStateException("Duplicate module ID");
    }
    private static Definition pack(String id, String title, String detail, String icon, String entry,
                                   List<String> capabilities, String prefix) {
        return new Definition(id, title, detail, icon, entry, Packaging.SIGNED_RESOURCE_PACK,
                capabilities, Arrays.asList(id), id, Arrays.asList(entry), prefix);
    }
    private static Definition builtIn(String id, String title, String detail, String icon,
                                      String entry, List<String> capabilities) {
        return new Definition(id, title, detail, icon, entry, Packaging.BUILT_IN, capabilities,
                Collections.emptyList(), null, Collections.emptyList(), null);
    }

    public static List<Definition> all() { return Collections.unmodifiableList(new ArrayList<>(MODULES.values())); }
    public static Definition find(String id) { return MODULES.get(id); }
    public static Definition forCapability(String id) { return CAPABILITIES.get(id); }
    public static List<String> resourcePackIds() { return RESOURCE_PACKS; }
    public static boolean isResourcePack(String id) { return RESOURCE_PACKS.contains(id); }
    public static String leaseForCapability(String id) {
        Definition module = forCapability(id);
        return module == null ? null : module.leaseModule;
    }
    public static String resourceModuleForActivity(String className) {
        if (className == null) return null;
        for (Definition module : MODULES.values()) {
            if (module.packaging != Packaging.SIGNED_RESOURCE_PACK) continue;
            if (module.activityNames.contains(className)
                    || (module.activityPrefix != null && className.startsWith(module.activityPrefix))) return module.id;
        }
        return null;
    }
}
