package cn.jianapp;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import cn.jianapp.viewer.core.ArchiveCatalog;
import cn.jianapp.viewer.core.TextPager;
import cn.jianapp.viewer.core.ViewerFormat;
import cn.jianapp.viewer.office.OfficePreview;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.util.List;
import java.util.Locale;

/** All parse/render operations run on one worker. Only cancel() is called from the UI. */
final class ViewerSession implements Closeable {
    static final int ARCHIVE_PAGE_ENTRIES = 80;
    private static final long MAX_CACHE_BYTES = 128L * 1024 * 1024;
    private static final long MAX_PIXELS = 4L * 1024 * 1024;
    private final ContentResolver resolver;
    private final File cacheDirectory;
    private final Uri uri;
    private final String suppliedMime;
    private final CancellationSignal signal = new CancellationSignal();
    private volatile boolean cancelled;
    private volatile InputStream activeInput;
    private TextPager pager;
    private PdfRenderer pdf;
    private File cached;
    private List<ArchiveCatalog.Entry> entries;
    private OfficePreview.Document office;
    private int position;
    private String name = "文件", mime;
    private long length = -1, archiveBytes;
    private ViewerFormat format;

    ViewerSession(Context context, Uri uri, String mime) {
        resolver = context.getApplicationContext().getContentResolver();
        cacheDirectory = new File(context.getCacheDir(), "viewer");
        this.uri = uri; suppliedMime = mime;
    }

    State first() throws IOException {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null)
            throw new ViewerException("INVALID_INPUT", "请通过系统文件选择器或来源应用打开 content 文件。");
        checkCancelled();
        mime = suppliedMime;
        String resolved = resolver.getType(uri);
        if (resolved != null && !resolved.equals("application/octet-stream")) mime = resolved;
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null, signal)) {
            if (cursor != null && cursor.moveToFirst()) {
                int n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME), s = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0 && !cursor.isNull(n)) name = safeName(cursor.getString(n));
                if (s >= 0 && !cursor.isNull(s)) length = cursor.getLong(s);
            }
        } catch (SecurityException e) { throw e; }
        catch (IllegalArgumentException ignored) { /* Some providers do not expose OpenableColumns. */ }
        checkCancelled();
        if (ViewerExtensions.supports(name, mime)) throw new ExtensionRequired(name, mime);
        format = ViewerFormat.detect(name, mime);
        if (format == ViewerFormat.UNSUPPORTED)
            throw new ViewerException("UNSUPPORTED_FORMAT", "暂未找到此格式的查看组件。办公文档请检查组件接入情况；RAR、7z 和旧版二进制文档请使用相应应用。格式详情可在文件工作台查看。");
        if (format.isText()) {
            pager = new TextPager(openInput());
            pager.next();
            return textState();
        }
        cacheInput();
        if (format == ViewerFormat.OFFICE) {
            office = OfficePreview.open(cached, name, mime);
            return officeState();
        }
        if (format == ViewerFormat.IMAGE) return imageState();
        if (format == ViewerFormat.PDF) {
            ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY);
            try { pdf = new PdfRenderer(descriptor); }
            catch (IOException | RuntimeException e) { descriptor.close(); throw new ViewerException("CORRUPT_OR_ENCRYPTED", "PDF 损坏、加密或系统暂不支持此文档。", e); }
            if (pdf.getPageCount() < 1) throw new ViewerException("CORRUPT_DOCUMENT", "PDF 没有可显示的页面。");
            return pdfState();
        }
        ArchiveCatalog.Catalog catalog;
        try { catalog = ArchiveCatalog.inspect(cached, format.archiveKind()); }
        catch (IOException error) {
            String reason = error.getMessage();
            // Only our archive validator's messages are suitable for presentation.
            String detail = reason != null && (reason.startsWith("压缩包") || reason.startsWith("TAR ") || reason.startsWith("ZIP 压缩包"))
                    ? reason : "压缩包损坏、加密或使用了不受支持的目录编码。";
            throw new ViewerException("ARCHIVE_REJECTED", detail, error);
        }
        entries = catalog.entries(); archiveBytes = catalog.totalBytes();
        return archiveState();
    }

    State step(boolean forward) throws IOException {
        checkCancelled();
        if (pager != null) {
            if (forward) pager.next(); else pager.previous();
            return textState();
        }
        if (office != null) return jump(position + (forward ? 1 : -1));
        int count = pdf != null ? pdf.getPageCount() : Math.max(1, (entries.size() + ARCHIVE_PAGE_ENTRIES - 1) / ARCHIVE_PAGE_ENTRIES);
        position = Math.max(0, Math.min(count - 1, position + (forward ? 1 : -1)));
        return pdf != null ? pdfState() : archiveState();
    }

    State jump(int index) throws IOException {
        checkCancelled();
        if (office == null) throw new ViewerException("INVALID_INPUT", "当前文件没有章节列表。");
        position = Math.max(0, Math.min(index, office.sections.size() - 1));
        return officeState();
    }

    private State officeState() {
        OfficePreview.Section section = office.sections.get(position);
        State result = state(section.text, null, section.label + " · " + (position + 1) + " / " + office.sections.size() + "\n" + office.notice,
                position > 0, position + 1 < office.sections.size());
        result.office = office;
        result.sections = new String[office.sections.size()];
        for (int i = 0; i < result.sections.length; i++) result.sections[i] = office.sections.get(i).label;
        result.sectionIndex = position;
        return result;
    }

    private State textState() {
        String note = "第 " + pager.pageNumber() + " 页 · " + pager.encoding + " · 每页约 1.6 万字符";
        if (format == ViewerFormat.HTML_SOURCE || format == ViewerFormat.SVG_SOURCE) note += "\n安全源码模式：脚本、链接、外部资源均不会执行或加载。";
        if (format == ViewerFormat.MARKDOWN) note += "\nMarkdown 源码阅读；编辑及排版预览可使用文档模块。";
        if (pager.firstCachedPage() > 1) note += "\n仅缓存最近 8 页；查看更早内容请点“从头读取”。";
        return state(pager.current(), null, note, pager.canPrevious(), pager.canNext());
    }

    private State imageState() throws IOException {
        checkCancelled();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(cached.getAbsolutePath(), options);
        int width = options.outWidth, height = options.outHeight;
        if (width <= 0 || height <= 0) throw new ViewerException("CORRUPT_OR_UNSUPPORTED", "图片损坏或系统不支持此图片格式。");
        if (width > 65536 || height > 65536 || (long) width * height > 200_000_000L)
            throw new ViewerException("LIMIT_EXCEEDED", "图片尺寸过大，已停止解码。");
        options.inSampleSize = 1;
        while ((long) Math.ceil(width / (double) options.inSampleSize) * (long) Math.ceil(height / (double) options.inSampleSize) > MAX_PIXELS)
            options.inSampleSize *= 2;
        options.inJustDecodeBounds = false; options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeFile(cached.getAbsolutePath(), options);
        if (bitmap == null) throw new ViewerException("CORRUPT_OR_UNSUPPORTED", "图片损坏或无法解码。");
        bitmap = orientBitmap(bitmap);
        if (cancelled) { bitmap.recycle(); checkCancelled(); }
        return state(null, bitmap, width + " × " + height + " · 适应窗口" + (options.inSampleSize > 1 ? " · 已缩采样" : "") + "\n动画图片显示静态帧；读取到 EXIF 方向时自动校正。", false, false);
    }

    private Bitmap orientBitmap(Bitmap source) {
        int orientation;
        try { orientation = new ExifInterface(cached.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL); }
        catch (IOException | RuntimeException unsupported) { return source; }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: matrix.setRotate(90); matrix.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: matrix.setRotate(270); matrix.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(270); break;
            default: return source;
        }
        try {
            Bitmap corrected = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
            if (corrected != source) source.recycle();
            return corrected;
        } catch (RuntimeException | OutOfMemoryError error) { source.recycle(); throw error; }
    }

    private State pdfState() throws IOException {
        checkCancelled();
        try (PdfRenderer.Page page = pdf.openPage(position)) {
            if (page.getWidth() <= 0 || page.getHeight() <= 0) throw new ViewerException("CORRUPT_DOCUMENT", "PDF 页面尺寸无效。");
            double scale = Math.min(2.0, 1600.0 / page.getWidth());
            scale = Math.min(scale, Math.sqrt(MAX_PIXELS / ((double) page.getWidth() * page.getHeight())));
            scale = Math.min(scale, 8192.0 / Math.max(page.getWidth(), page.getHeight()));
            int w = Math.max(1, (int) Math.floor(page.getWidth() * scale)), h = Math.max(1, (int) Math.floor(page.getHeight() * scale));
            Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            try {
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                checkCancelled();
                String note = "第 " + (position + 1) + " / " + pdf.getPageCount() + " 页";
                String pageText = null;
                if (android.os.Build.VERSION.SDK_INT >= 35) {
                    try {
                        pageText = extractPageText(page);
                        if (pageText == null) note += " · 本页文字超过 20 万字符";
                        else if (pageText.isEmpty()) note += " · 本页没有可提取文字";
                        else note += " · 可提取本页文字，顺序可能与排版不同";
                    } catch (RuntimeException unsupported) { note += " · 无法提取本页文字"; }
                } else note += " · 提取文字需要 Android 15 或更高版本";
                checkCancelled();
                State result = state(null, bitmap, note, position > 0, position + 1 < pdf.getPageCount());
                result.sectionIndex = position;
                result.pageText = pageText;
                return result;
            } catch (IOException | RuntimeException | OutOfMemoryError e) { bitmap.recycle(); throw e; }
        }
    }

    @android.annotation.TargetApi(35)
    private String extractPageText(PdfRenderer.Page page) throws IOException {
        StringBuilder out = new StringBuilder();
        for (android.graphics.pdf.content.PdfPageTextContent item : page.getTextContents()) {
            checkCancelled();
            String value = item.getText();
            if (value.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            if (value.length() > TextDraftStore.MAX_CONTENT_CHARS - out.length()) return null;
            out.append(value);
        }
        return out.toString().trim();
    }

    private State archiveState() {
        StringBuilder text = new StringBuilder();
        int start = position * ARCHIVE_PAGE_ENTRIES, end = Math.min(entries.size(), start + ARCHIVE_PAGE_ENTRIES);
        for (int i = start; i < end; i++) {
            ArchiveCatalog.Entry e = entries.get(i);
            text.append(e.directory() ? "[目录] " : "[文件] ").append(e.name()).append('\n');
            if (!e.directory()) text.append("       ").append(size(e.size())).append('\n');
        }
        if (entries.isEmpty()) text.append("此压缩包目录为空。");
        return state(text.toString(), null, entries.size() + " 个条目 · 声明展开 " + size(archiveBytes) + "\n仅浏览目录，不解压、不执行成员；目录可读不代表成员内容完整。\n第 " + (position + 1) + " / " + Math.max(1, (entries.size() + ARCHIVE_PAGE_ENTRIES - 1) / ARCHIVE_PAGE_ENTRIES) + " 页", position > 0, end < entries.size());
    }

    private State state(String text, Bitmap bitmap, String note, boolean previous, boolean next) {
        return new State(name, mime, (mime == null ? "未知类型" : mime) + (length >= 0 ? " · " + size(length) : ""), text, bitmap, note, previous, next, format.isText());
    }

    private InputStream openInput() throws IOException {
        checkCancelled();
        AssetFileDescriptor descriptor = resolver.openAssetFileDescriptor(uri, "r", signal);
        if (descriptor == null) throw new ViewerException("READ_FAILED", "文件提供方没有返回可读文件。");
        InputStream stream;
        try { stream = descriptor.createInputStream(); }
        catch (IOException | RuntimeException error) { descriptor.close(); throw error; }
        activeInput = stream;
        if (cancelled) { stream.close(); checkCancelled(); }
        return stream;
    }

    private void cacheInput() throws IOException {
        if (length > MAX_CACHE_BYTES) throw new ViewerException("LIMIT_EXCEEDED", "图片、PDF 和压缩包首版支持最大 128 MiB；文本支持流式分页。");
        if (!cacheDirectory.isDirectory() && !cacheDirectory.mkdirs()) throw new ViewerException("STORAGE_ERROR", "无法建立临时缓存，请检查应用存储空间。");
        // Never touch source files. Remove only this module's expired private snapshots.
        File[] stale = cacheDirectory.listFiles();
        if (stale != null) for (File file : stale) {
            if (file.isFile() && file.getName().startsWith("view-") && file.getName().endsWith(".tmp") && System.currentTimeMillis() - file.lastModified() > 86400000L) file.delete();
        }
        cached = File.createTempFile("view-", ".tmp", cacheDirectory);
        long count = 0;
        try (InputStream input = openInput(); FileOutputStream output = new FileOutputStream(cached)) {
            byte[] buffer = new byte[32768]; int n;
            while ((n = input.read(buffer)) != -1) {
                checkCancelled(); count += n;
                if (count > MAX_CACHE_BYTES) throw new ViewerException("LIMIT_EXCEEDED", "文件实际内容超过 128 MiB，已停止读取。");
                output.write(buffer, 0, n);
            }
        } finally { activeInput = null; }
        checkCancelled();
    }

    void cancel() {
        cancelled = true;
        // Provider cancellation and close can block, so neither runs on the main thread.
        Thread closer = new Thread(() -> {
            try { signal.cancel(); } catch (RuntimeException ignored) { }
            InputStream stream = activeInput;
            if (stream != null) try { stream.close(); } catch (IOException ignored) { }
        }, "viewer-cancel");
        closer.setDaemon(true); closer.start();
    }

    private void checkCancelled() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new ViewerException("CANCELLED", "读取已取消。");
    }

    @Override public void close() {
        if (pager != null) { try { pager.close(); } catch (IOException ignored) { } pager = null; }
        InputStream stream = activeInput; activeInput = null;
        if (stream != null) try { stream.close(); } catch (IOException ignored) { }
        if (pdf != null) { try { pdf.close(); } catch (RuntimeException ignored) { } pdf = null; }
        entries = null;
        office = null;
        if (cached != null) { cached.delete(); cached = null; }
    }

    String displayName() { return name; }
    long displaySize() { return length; }
    String mimeType() { return mime; }

    static String safeName(String value) {
        if (value == null || value.trim().isEmpty()) return "文件";
        String clean = value.replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", "_");
        if (clean.length() <= 240) return clean;
        int start = clean.length() - 240;
        if (Character.isLowSurrogate(clean.charAt(start))) start++;
        return clean.substring(start);
    }
    static String size(long bytes) { return bytes < 1024 ? bytes + " B" : bytes < 1048576 ? String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0) : String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0); }
    static String errorCode(Throwable e) {
        if (e instanceof ViewerException) return ((ViewerException) e).code;
        if (e instanceof OfficePreview.PreviewException) return ((OfficePreview.PreviewException) e).code;
        if (e instanceof SecurityException) return "PERMISSION_DENIED";
        if (e instanceof CharacterCodingException) return "UNSUPPORTED_ENCODING";
        if (e instanceof TextPager.BinaryFileException) return "BINARY_FILE";
        if (e instanceof OutOfMemoryError) return "LIMIT_EXCEEDED";
        return "READ_FAILED";
    }
    static String errorMessage(Throwable e) {
        if (e instanceof ViewerException) return e.getMessage();
        if (e instanceof OfficePreview.PreviewException) return e.getMessage();
        if (e instanceof SecurityException) return "没有读取权限，或授权已撤销。请返回来源应用重新打开文件。";
        if (e instanceof CharacterCodingException) return "文本编码无效。支持 UTF-8 和带 BOM 的 UTF-16，请转换编码后打开。";
        if (e instanceof TextPager.BinaryFileException) return e.getMessage();
        if (e instanceof OutOfMemoryError) return "当前可用内存不足，请关闭其他页面或选择较小的文件。";
        // Do not display provider exception details: they may contain private paths or tokens.
        return "读取失败：文件可能损坏、超出安全限制、已被移动，或存储空间不足。";
    }

    static final class State {
        final String name, mime, metadata, text, note;
        final Bitmap bitmap;
        final boolean previous, next, restart;
        OfficePreview.Document office;
        String pageText;
        String[] sections;
        int sectionIndex;
        State(String name, String mime, String metadata, String text, Bitmap bitmap, String note, boolean previous, boolean next, boolean restart) {
            this.name = name; this.mime = mime; this.metadata = metadata; this.text = text; this.bitmap = bitmap; this.note = note;
            this.previous = previous; this.next = next; this.restart = restart;
        }
        void dispose() { if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle(); }
    }

    static final class ViewerException extends IOException {
        final String code;
        ViewerException(String code, String message) { super(message); this.code = code; }
        ViewerException(String code, String message, Throwable cause) { super(message, cause); this.code = code; }
    }

    static final class ExtensionRequired extends IOException {
        final String name, mime;
        ExtensionRequired(String name, String mime) { this.name = name; this.mime = mime; }
    }
}
