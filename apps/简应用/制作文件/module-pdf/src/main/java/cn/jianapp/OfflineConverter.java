package cn.jianapp;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.system.Os;

import org.libreoffice.kit.Document;
import org.libreoffice.kit.LibreOfficeKit;
import org.libreoffice.kit.Office;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.Enumeration;

/** Real on-device Word to PDF conversion using the bundled LibreOffice engine. */
public final class OfflineConverter {
    public interface Progress {
        /** Invoked on the calling worker thread; UI code must post to its main thread. */
        void onProgress(String message);
    }

    private static final String ENGINE_VERSION = "26.2.6.3";
    private static final String ASSET_REVISION = "jian-bootstrap-2";
    private static Office office;
    private static boolean initializationFailed;

    private OfflineConverter() { }

    /**
     * Call from one background executor, never the main thread. The input must
     * be a private local copy obtained through Android's document picker.
     * Output must not exist; successful output is published only after validation.
     */
    public static synchronized File convert(Context context, File input, File output,
                                            Progress progress) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("请在后台线程转换文件。");
        }
        if (context == null || input == null || output == null) {
            throw new IllegalArgumentException("转换文件参数不完整。");
        }
        input = input.getCanonicalFile();
        output = output.getCanonicalFile();
        if (!input.isFile() || !input.canRead() || input.length() == 0) {
            throw new IOException("Word 文件为空或无法读取，请重新选择。");
        }
        String lowerName = input.getName().toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".doc") && !lowerName.endsWith(".docx")) {
            throw new IOException("目前支持 .doc 和 .docx 文件。");
        }
        validateWord(input, lowerName.endsWith(".docx"));
        if (input.equals(output) || output.exists()) {
            throw new IOException("PDF 保存路径已存在，请使用新的文件名。");
        }
        File parent = output.getParentFile();
        ensureDirectory(parent);
        emit(progress, "正在准备离线转换引擎…");
        initialize(context.getApplicationContext(), progress);

        File temporary = File.createTempFile("jian-pdf-", ".pdf", parent);
        Document document = null;
        boolean completed = false;
        try {
            emit(progress, "正在读取 Word 文档…");
            // The source is only loaded. No Save/TakeOwnership or editing command
            // is issued, so the original Word file is never modified.
            document = office.documentLoad(Uri.fromFile(input).toString());
            if (document == null) {
                throw new IOException("无法打开文档。文件可能损坏、加密或格式不受支持。"
                        + engineDetail());
            }
            if (document.getDocumentType() != Document.DOCTYPE_TEXT) {
                throw new IOException("此文件不是可转换的 Word 文本文档。");
            }
            emit(progress, "正在排版并生成 PDF…");
            document.saveAs(Uri.fromFile(temporary).toString(), "pdf", "");
            emit(progress, "正在检查 PDF…");
            validatePdf(temporary);
            // Never overwrite an existing user file, even if it appeared mid-job.
            if (output.exists() || !temporary.renameTo(output)) {
                throw new IOException("无法保存 PDF，请检查存储空间后重试。");
            }
            completed = true;
            emit(progress, "转换完成");
            return output;
        } catch (UnsatisfiedLinkError | NoClassDefFoundError e) {
            throw new IOException("离线引擎与设备不兼容，请安装适合此手机的应用版本。", e);
        } finally {
            if (document != null) {
                // Keep the process-wide Office alive, but release each document.
                document.destroy();
            }
            if (!completed && temporary.exists()) {
                temporary.delete();
            }
        }
    }

    private static void initialize(Context context, Progress progress) throws Exception {
        if (office != null) return;
        if (initializationFailed) {
            throw new IOException("离线引擎初始化失败，请关闭应用后重新打开。");
        }
        File engineDirectory = new File(ModuleDataStore.root(context,"pdf"), "runtime");
        ensureDirectory(engineDirectory);
        File marker = new File(engineDirectory, ".assets-ready");
        String expected = ENGINE_VERSION + ":" + ASSET_REVISION;
        if (!marker.isFile() || !expected.equals(readUtf8(marker))) {
            emit(progress, "首次使用：正在准备本地排版资源…");
            String[] unpack = new File(ModuleDataStore.root(context,"pdf"),"assets/unpack").list();
            if (unpack == null || unpack.length == 0) {
                throw new IOException("安装包缺少离线转换资源，请重新安装完整版本。");
            }
            copyImportedTree(new File(ModuleDataStore.root(context,"pdf"),"assets/unpack"), engineDirectory);
            prepareFontConfig(engineDirectory);
            requireFile(new File(engineDirectory, "program/sofficerc"));
            requireFile(new File(engineDirectory, "program/udkapi.rdb"));
            requireFile(new File(engineDirectory, "program/offapi.rdb"));
            writeUtf8(marker, expected);
        }
        ensureDirectory(new File(engineDirectory, "cache"));
        // Upstream bootstraprc resolves native libs through $APP_DATA_DIR/lib.
        // Use the package manager's extracted native-library directory.
        File nativeLink = new File(engineDirectory, "lib");
        String nativePath = new File(ModuleDataStore.root(context,"pdf"),"lib/"+ModuleDataStore.metadata(context,"pdf").optString("abi")).getAbsolutePath();
        String oldTarget = null;
        try { oldTarget = Os.readlink(nativeLink.getPath()); } catch (Exception ignored) { }
        if (oldTarget != null && !oldTarget.equals(nativePath)) {
            if (!nativeLink.delete()) throw new IOException("无法更新引擎路径。");
        }
        if (!nativeLink.exists()) Os.symlink(nativePath, nativeLink.getPath());

        try {
            // Same JNI class and ABI as the matching F-Droid LibreOffice binary.
            LibreOfficeKit.putenv("SAL_LOG=-WARN-INFO");
            LibreOfficeKit.putenv("SAL_LOK_OPTIONS=compact_fonts");
            // The app now has Internet permission for Bilibili. The separate
            // conversion process must still treat document resources as local.
            for(String name:new String[]{"http_proxy","https_proxy","ftp_proxy","ALL_PROXY"})
                LibreOfficeKit.putenv(name+"=http://127.0.0.1:9");
            LibreOfficeKit.putenv("NO_PROXY=");LibreOfficeKit.putenv("no_proxy=");
            LibreOfficeKit.init(context, engineDirectory);
            ByteBuffer handle = LibreOfficeKit.getLibreOfficeKitHandle();
            if (handle == null) throw new IOException("无法启动离线转换引擎。");
            office = new Office(handle);
            // Do not opt into password callbacks: those can block native loading
            // until a password response is sent. Encrypted files fail explicitly.
            office.setOptionalFeatures(0L);
        } catch (UnsatisfiedLinkError | NoClassDefFoundError e) {
            initializationFailed = true;
            throw new IOException("安装包缺少兼容的离线引擎，请安装适合此手机的版本。", e);
        } catch (Exception e) {
            initializationFailed = true;
            throw e;
        }
    }

    private static void validatePdf(File file) throws IOException {
        if (!file.isFile() || file.length() < 32) {
            throw new IOException("引擎未生成有效的 PDF。" + engineDetail());
        }
        byte[] header = new byte[5];
        try (FileInputStream stream = new FileInputStream(file)) {
            if (stream.read(header) != 5 || !"%PDF-".equals(new String(header, StandardCharsets.US_ASCII))) {
                throw new IOException("转换结果不是有效的 PDF。" + engineDetail());
            }
        }
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor)) {
            if (renderer.getPageCount() < 1) throw new IOException("生成的 PDF 没有页面。");
            try (PdfRenderer.Page firstPage = renderer.openPage(0)) {
                if (firstPage.getWidth() <= 0 || firstPage.getHeight() <= 0) {
                    throw new IOException("生成的 PDF 页面无效。");
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("无法读取生成的 PDF，请检查原文档后重试。", e);
        }
    }

    private static void validateWord(File input, boolean docx) throws IOException {
        if (!docx) {
            byte[] magic = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
                    (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
            byte[] actual = new byte[8];
            try (FileInputStream stream = new FileInputStream(input)) {
                if (stream.read(actual) != 8) throw new IOException("不是有效的 .doc 文件。");
            }
            for (int i = 0; i < magic.length; i++) {
                if (actual[i] != magic[i]) throw new IOException("不是有效的 .doc 文件。");
            }
            return;
        }
        // LibreOffice's auto detector may treat arbitrary bytes as a text file.
        // Check that a .docx really is an OOXML Word package first.
        try (ZipFile archive = new ZipFile(input)) {
            if (archive.getEntry("[Content_Types].xml") == null
                    || archive.getEntry("_rels/.rels") == null
                    || archive.getEntry("word/document.xml") == null) {
                throw new IOException("不是有效的 .docx 文件，或文档已损坏。");
            }
            long expanded = 0;
            int count = 0;
            Enumeration<? extends ZipEntry> entries = archive.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (++count > 5000 || entry.getSize() < 0
                        || (expanded += entry.getSize()) > 300L * 1024 * 1024) {
                    throw new IOException("Word 压缩包内容过大或不完整。");
                }
            }
        } catch (java.util.zip.ZipException e) {
            throw new IOException("不是有效的 .docx 文件，或文档已损坏。", e);
        }
    }

    private static String engineDetail() {
        if (office == null) return "";
        String error = office.getError();
        return error == null || error.trim().isEmpty() ? "" : "\n引擎信息：" + error;
    }

    private static void prepareFontConfig(File engineDirectory) throws IOException {
        File config = new File(engineDirectory, "etc/fonts/fonts.conf");
        requireFile(config);
        String xml = readUtf8(config);
        String cache = xmlEscape(new File(engineDirectory, "fontconfig").getAbsolutePath());
        String fonts = xmlEscape(new File(engineDirectory, "user/fonts").getAbsolutePath());
        // The upstream APK contains its original app id in the font-cache path.
        xml = xml.replaceAll("<cachedir>[^<]*</cachedir>", "<cachedir>" + cache + "</cachedir>");
        xml = xml.replace("<dir>/system/fonts</dir>", "<dir>/system/fonts</dir>\n<dir>" + fonts + "</dir>");
        writeUtf8(config, xml);
        ensureDirectory(new File(engineDirectory, "fontconfig"));
    }

    private static String xmlEscape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void copyImportedTree(File source,File target)throws IOException {if(source.isDirectory()){ensureDirectory(target);File[] items=source.listFiles();if(items!=null)for(File child:items)copyImportedTree(child,new File(target,child.getName()));}else try(InputStream in=new FileInputStream(source);java.io.OutputStream out=new FileOutputStream(target)){byte[] buffer=new byte[65536];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);}}
    private static void copyAssetTree(AssetManager assets, String source, File target) throws IOException {
        String[] children = assets.list(source);
        if (children != null && children.length > 0) {
            ensureDirectory(target);
            for (String name : children) copyAssetTree(assets, source + "/" + name, new File(target, name));
        } else {
            ensureDirectory(target.getParentFile());
            try (InputStream input = assets.open(source);
                 FileOutputStream output = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
        }
    }

    private static String readUtf8(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeUtf8(File file, String value) throws IOException {
        try (FileOutputStream stream = new FileOutputStream(file)) {
            stream.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) {
            throw new IOException("无法创建应用存储目录，请检查可用空间。");
        }
    }

    private static void requireFile(File file) throws IOException {
        if (!file.isFile() || file.length() == 0) throw new IOException("离线资源不完整：" + file.getName());
    }

    private static void emit(Progress progress, String message) {
        if (progress != null) progress.onProgress(message);
    }
}

