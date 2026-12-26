package cn.jianapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.Context;
import android.net.Uri;

/** Shared workbench entry to the existing Markdown workspace, with a no-engine text fallback. */
final class ViewerDocuments {
    private ViewerDocuments() { }
    static void markdown(Activity activity, Uri source, String name) {
        Runnable fallback = () -> activity.startActivity(source == null ? TextEditorActivity.create(activity, "md")
                : TextEditorActivity.edit(activity, source, "text/markdown", name));
        if (!supported(activity)) {
            new AlertDialog.Builder(activity).setTitle("Markdown 文档")
                    .setMessage("排版编辑需要兼容的“文档编辑”数据包。可以先用源码编辑器创建、编辑并保存 .md，已有草稿会保留。")
                    .setPositiveButton("源码编辑", (d, w) -> fallback.run())
                    .setNeutralButton("导入数据包", (d, w) -> {
                        try { activity.startActivity(new Intent().setClassName(activity, "cn.jianapp.ModuleManagerActivity")); }
                        catch (RuntimeException e) { ToolUi.error(activity, "暂时无法打开模块管理器。"); }
                    }).setNegativeButton("取消", null).show();
            return;
        }
        if (ModuleRuntime.needsRestart("documents")) { ModuleRuntime.requestRestart(activity); return; }
        Intent intent = new Intent().setClassName(activity, "cn.jianapp.MarkdownActivity");
        if (source == null) {
            try {
                intent = newMarkdown(activity, "新建文档.md", "# 新文档\n\n在这里开始写作。\n");
            } catch (ReflectiveOperationException | RuntimeException incompatible) { fallback.run(); return; }
        }
        else {
            intent.setAction(Intent.ACTION_VIEW).setDataAndType(source, "text/markdown");
            intent.setClipData(ClipData.newRawUri("Markdown 文档", source));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        try { activity.startActivity(intent); }
        catch (RuntimeException e) {
            new AlertDialog.Builder(activity).setTitle("排版编辑暂不可用").setMessage("可使用源码编辑继续，原文件与草稿均保留。")
                    .setPositiveButton("源码编辑", (d, w) -> fallback.run()).setNegativeButton("取消", null).show();
        }
    }
    static Intent newMarkdown(Context context, String name, String text) throws ReflectiveOperationException {
        return (Intent) Class.forName("cn.jianapp.MarkdownActivity")
                .getMethod("newDocumentIntent", Context.class, String.class, String.class)
                .invoke(null, context, name, text);
    }
    static boolean supported(Context context) {
        if (ModuleRegistry.find(context, "documents") == null) return false;
        try { return Boolean.TRUE.equals(Class.forName("cn.jianapp.MarkdownActivity")
                .getMethod("isDocumentPackSupported", Context.class).invoke(null, context)); }
        catch (ReflectiveOperationException | RuntimeException incompatible) { return false; }
    }
}
