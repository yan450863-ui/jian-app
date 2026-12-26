package cn.jianapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import cn.jianapp.viewer.office.OfficePreview;

/** Host registration: ViewerExtensions.registerOffice(new OfficeEntry()). */
public final class OfficeEntry implements ViewerExtensions.Handler {
    static final String EXTRA_NAME = "cn.jianapp.office.DISPLAY_NAME";

    @Override public boolean supports(String displayName, String mime) { return OfficePreview.supports(displayName, mime); }

    @Override public Intent intent(Context context, Uri content, String mime, String displayName) {
        if (content == null || !"content".equals(content.getScheme())) throw new IllegalArgumentException("办公预览仅接受 content URI");
        Intent result = new Intent(context, OfficePreviewActivity.class).setAction(Intent.ACTION_VIEW)
                .setDataAndType(content, mime == null ? "application/octet-stream" : mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        result.setClipData(ClipData.newRawUri("办公文档", content));
        if (displayName != null) result.putExtra(EXTRA_NAME, displayName);
        if (!(context instanceof Activity)) result.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return result;
    }

    @Override public String description() {
        return "DOCX / XLSX / PPTX / ODT / ODS / ODP：可复制当前部分或全部文字，另存为 TXT 或 Markdown 副本，原排版不保留。DOC / XLS / PPT / RTF 请转为 PDF 或使用其他应用。";
    }
}
