package cn.jianapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Parcelable;
import android.webkit.MimeTypeMap;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** User-confirmed fallback; queries targets, excludes our package, grants READ only. */
final class ViewerFallback {
    private static final String DOC_MIME = "application/msword";
    private static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private ViewerFallback() { }

    static String type(String name, String mime) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        String extension = dot < 0 ? "" : n.substring(dot + 1);
        switch (extension) {
            case "doc": return DOC_MIME;
            case "docx": return DOCX_MIME;
            case "xls": return "application/vnd.ms-excel";
            case "ppt": return "application/vnd.ms-powerpoint";
            case "rtf": return "application/rtf";
            default:
                String known = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                if (known != null) return known;
                return mime != null && mime.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")
                        ? mime : "application/octet-stream";
        }
    }

    static boolean isWord(String name, String mime) {
        return hasExtension(name, ".doc") || isDocx(name) || DOC_MIME.equals(mime) || DOCX_MIME.equals(mime);
    }

    static boolean isDocx(String name) {
        return hasExtension(name, ".docx");
    }

    private static boolean hasExtension(String name, String extension) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(extension);
    }

    static void convertWord(Activity activity, Uri source, String mime, int request, Runnable onStarted) {
        if (source == null || !"content".equals(source.getScheme()) || source.getAuthority() == null
                || source.getAuthority().isEmpty()) {
            ToolUi.error(activity, "无法读取来源文档，请重新选择文件。");
            return;
        }
        if (ModuleRegistry.find(activity, "pdf") == null) {
            new MaterialAlertDialogBuilder(activity).setTitle("导入 Word 转 PDF 模块")
                    .setMessage("导入数据包后，返回此文档即可转换。原文件保持不变。")
                    .setPositiveButton("导入数据包", (d, w) -> {
                        try { activity.startActivity(new Intent().setClassName(activity, "cn.jianapp.ModuleManagerActivity")); }
                        catch (RuntimeException e) { ToolUi.error(activity, "无法打开模块管理器，请从首页进入后导入数据包。"); }
                    }).setNegativeButton("取消", null).show();
        } else {
            if (ModuleRuntime.needsRestart("pdf")) { ModuleRuntime.requestRestart(activity); return; }
            Intent intent = new Intent(Intent.ACTION_VIEW).setClassName(activity, "cn.jianapp.MainActivity").setDataAndType(source, mime);
            intent.setClipData(ClipData.newRawUri("待转换文档", source)); intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { activity.startActivityForResult(intent, request); onStarted.run(); }
            catch (SecurityException error) { ToolUi.error(activity, "无法向转换模块提供读取权限，请重新选择文件。"); }
            catch (RuntimeException error) { ToolUi.error(activity, "暂时无法打开 Word 转 PDF，请检查模块数据包。"); }
        }
    }

    static void systemOpen(Activity activity, Uri source, String name, String mime, int request, Runnable onStarted) {
        if (source == null || !"content".equals(source.getScheme())) {
            ToolUi.error(activity, "没有可授权的 content 文件，请重新选择文件。"); return;
        }
        new AlertDialog.Builder(activity).setTitle("选择其他应用打开")
                .setMessage("将由你选择的应用读取“" + ViewerSession.safeName(name) + "”。仅授予当前文件临时读取权限，不授予写入或全部文件权限。")
                .setPositiveButton("继续选择", (d, w) -> choose(activity, source, name, mime, request, onStarted))
                .setNegativeButton("取消", null).show();
    }

    private static void choose(Activity activity, Uri source, String name, String mime, int request, Runnable onStarted) {
        Intent base = new Intent(Intent.ACTION_VIEW).setDataAndType(source, type(name, mime));
        base.setClipData(ClipData.newRawUri("只读文件", source));
        base.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            List<ResolveInfo> resolved = activity.getPackageManager().queryIntentActivities(base, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            ArrayList<Intent> targets = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (ResolveInfo item : resolved) {
                if (item.activityInfo == null || !item.activityInfo.exported || !item.activityInfo.enabled
                        || activity.getPackageName().equals(item.activityInfo.packageName)) continue;
                ComponentName component = new ComponentName(item.activityInfo.packageName, item.activityInfo.name);
                if (seen.add(component.flattenToString())) targets.add(new Intent(base).setComponent(component));
            }
            if (targets.isEmpty()) { ToolUi.error(activity, "没有找到能打开此格式的其他应用。可安装相应应用后重试，或先转换为 PDF。"); return; }
            Intent first = targets.remove(0);
            Intent chooser = Intent.createChooser(first, "选择应用 · 只读打开");
            if (!targets.isEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.toArray(new Parcelable[0]));
            chooser.setClipData(ClipData.newRawUri("只读文件", source));
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivityForResult(chooser, request);
            onStarted.run();
        } catch (RuntimeException e) { ToolUi.error(activity, "暂时无法交给其他应用，来源可能不允许转授读取权限。请从原文件管理器重新打开。"); }
    }
}
