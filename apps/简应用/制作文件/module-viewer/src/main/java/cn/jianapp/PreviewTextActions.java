package cn.jianapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.Toast;
import cn.jianapp.viewer.office.OfficePreview;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.UUID;
import java.util.concurrent.Executor;

/** Only extracted text crosses into a new editor document. Never forward the source URI. */
final class PreviewTextActions {
    private PreviewTextActions() { }

    static boolean available(OfficePreview.Document doc) {
        for (OfficePreview.Section section : doc.sections) if (section.hasText) return true;
        return false;
    }

    static void office(Activity activity, Context theme, Executor worker, OfficePreview.Document doc,
                       int index, String name, boolean edit) {
        OfficePreview.Section current = doc.sections.get(index);
        if (doc.sections.size() == 1 || !current.hasText) {
            officeScope(activity, theme, worker, doc, index, name, edit, !current.hasText);
            return;
        }
        new MaterialAlertDialogBuilder(theme).setTitle(edit ? "编辑哪些文字？" : "复制哪些文字？")
                .setItems(new String[]{"当前部分 · " + current.label, "全部可提取文字"},
                        (dialog, which) -> officeScope(activity, theme, worker, doc, index, name, edit, which == 1))
                .setNegativeButton("取消", null).show();
    }

    private static void officeScope(Activity activity, Context theme, Executor worker, OfficePreview.Document doc,
                                    int index, String name, boolean edit, boolean all) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < doc.sections.size(); i++) {
            OfficePreview.Section part = doc.sections.get(i);
            if (!part.hasText || (!all && index != i)) continue;
            if (all && !part.continuation) {
                if (value.length() > 0) value.append("\n\n");
                if (doc.format != OfficePreview.Format.DOCX && doc.format != OfficePreview.Format.ODT)
                    value.append(part.label).append('\n');
            }
            if (part.text.length() > TextDraftStore.MAX_CONTENT_CHARS - value.length()) {
                ToolUi.error(activity, "全部文字超过 20 万字符，请选择有文字的部分分次操作。"); return;
            }
            value.append(part.text);
        }
        if (value.length() == 0) return;
        if (edit) edit(activity, theme, worker, name, !all && doc.sections.size() > 1 ? "第" + (index + 1) + "部分" : "", value.toString());
        else copy(activity, value.toString());
    }

    static void copy(Activity activity, String value) {
        try {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            if (clipboard == null) throw new IllegalStateException();
            clipboard.setPrimaryClip(ClipData.newPlainText("文档文字", value));
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(activity, "已复制文字", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException failed) { ToolUi.error(activity, "系统未能复制文字，请缩小选区后重试。"); }
    }

    static void edit(Activity activity, Context theme, Executor worker, String name, String part, String value) {
        String base = name.replaceAll("[\\p{Cntrl}\\p{Cf}\\\\/:*?\"<>|]+", "_").replaceFirst("\\.[^.]+$", "");
        if (base.length() > 80) base = base.substring(0, Character.isHighSurrogate(base.charAt(79)) ? 79 : 80);
        String stem = base + (part.isEmpty() ? "" : "-" + part) + "-文字副本";
        boolean layout = ViewerDocuments.supported(activity) && !ModuleRuntime.needsRestart("documents");
        new MaterialAlertDialogBuilder(theme).setTitle("编辑文字副本")
                .setMessage("仅提取文字，不保留原排版、图片和计算功能。修改后另存，原文件保持不变。\n\n" +
                        (layout ? "Markdown 会按语法排版。要保留文字原样，请选 TXT。" : "Markdown 使用源码编辑。安装并启用文档编辑模块后可排版。"))
                .setPositiveButton("Markdown", (d, w) -> {
                    if (layout) {
                        try {
                            Intent draft = ViewerDocuments.newMarkdown(activity, stem + ".md", value);
                            activity.startActivity(draft); return;
                        } catch (ReflectiveOperationException | RuntimeException unavailable) {
                            Toast.makeText(activity, "排版不可用，转为源码编辑", Toast.LENGTH_SHORT).show();
                        }
                    }
                    draft(activity, worker, stem, "md", value);
                }).setNeutralButton("TXT", (d, w) -> draft(activity, worker, stem, "txt", value))
                .setNegativeButton("取消", null).show();
    }

    private static void draft(Activity activity, Executor worker, String stem, String ext, String value) {
        worker.execute(() -> {
            String id = UUID.randomUUID().toString();
            try {
                TextDraftStore.save(activity, new TextDraftStore.Draft(id, stem + "." + ext, ext,
                        ext.equals("md") ? "text/markdown" : "text/plain", value, true, 0L), 0L);
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && !activity.isChangingConfigurations())
                        activity.startActivity(TextEditorActivity.resume(activity, id));
                });
            } catch (java.io.IOException | RuntimeException e) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) ToolUi.error(activity, "无法保存文字副本，请检查可用空间。");
                });
            }
        });
    }
}
