package cn.jianapp;

import android.content.Context;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

/** Host registers an optional Office handler at Application startup. No app-layer dependency. */
public final class ViewerExtensions {
    public interface Handler {
        /** Pure metadata check, may run on a worker. Never open content or retain an Activity. */
        boolean supports(String displayName, String mime);
        /** Explicit in-host Activity only; it must validate and bound its own content parsing. */
        Intent intent(Context context, Uri content, String mime, String displayName);
        String description();
    }
    private static volatile Handler office;
    private ViewerExtensions() { }
    public static void registerOffice(Handler handler) { office = handler; }
    static boolean supports(String name, String mime) { Handler h = office; return h != null && h.supports(name, mime); }
    public static String officeDescription() { Handler h = office; return h == null ? "DOCX / XLSX / PPTX / ODT / ODS / ODP 内容预览；支持内容页、工作表、幻灯片选择。原始排版、图片、图表、宏不显示；公式不重新计算。旧 DOC/XLS/PPT、RTF 请先转 PDF。" : h.description(); }
    static Intent officeIntent(Context context, Uri uri, String mime, String name) {
        Handler h = office;
        if (h == null || !h.supports(name, mime)) return null;
        Intent result = h.intent(context, uri, mime, name);
        if (result == null || result.getComponent() == null || !context.getPackageName().equals(result.getComponent().getPackageName()))
            throw new IllegalArgumentException("Office 扩展必须使用宿主内的明确 Activity");
        result.setDataAndType(uri, mime == null ? "application/octet-stream" : mime);
        result.setClipData(ClipData.newRawUri("办公文档", uri));
        result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return result;
    }
}
