package cn.jianapp.viewer.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Content is never executed; MIME/name are routing hints, not parser trust. */
public enum ViewerFormat {
    TEXT, MARKDOWN, HTML_SOURCE, SVG_SOURCE, IMAGE, PDF, ZIP, TAR, TGZ, OFFICE, UNSUPPORTED;

    private static final Set<String> TEXT_EXT = new HashSet<>(Arrays.asList(
            "txt", "log", "csv", "tsv", "json", "jsonl", "xml", "yaml", "yml", "toml", "ini", "conf",
            "properties", "java", "kt", "kts", "js", "jsx", "ts", "tsx", "css", "scss", "less", "py",
            "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "sh", "bash", "ps1", "bat", "cmd",
            "sql", "gradle", "dart", "swift", "vue", "svelte", "r", "lua", "tex", "gitignore"));

    public static ViewerFormat detect(String name, String mime) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String m = mime == null ? "" : mime.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        String ext = dot < 0 ? "" : n.substring(dot + 1);
        // Active formats remain source text even when the sender supplies a misleading MIME.
        if (ext.equals("svg") || m.equals("image/svg+xml")) return SVG_SOURCE;
        if (ext.equals("html") || ext.equals("htm") || ext.equals("xhtml") || m.equals("text/html") || m.equals("application/xhtml+xml")) return HTML_SOURCE;
        // Known extensions win over erroneous provider MIME, except the active-source rules
        // above. Each selected parser still validates the actual file before showing content.
        if (Arrays.asList("doc", "xls", "ppt", "rtf").contains(ext)) return UNSUPPORTED;
        if (n.endsWith(".tar.gz") || ext.equals("tgz")) return TGZ;
        if (ext.equals("tar")) return TAR;
        if (Arrays.asList("zip", "jar", "apk").contains(ext)) return ZIP;
        if (ext.equals("pdf")) return PDF;
        if (Arrays.asList("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif").contains(ext)) return IMAGE;
        if (ext.equals("md") || ext.equals("markdown")) return MARKDOWN;
        if (Arrays.asList("docx", "xlsx", "pptx", "odt", "ods", "odp").contains(ext)) return OFFICE;
        if (TEXT_EXT.contains(ext) || n.equals("readme") || n.equals("license") || n.equals("dockerfile") || n.equals("makefile")) return TEXT;
        if (Arrays.asList("application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint", "application/rtf", "text/rtf").contains(m)) return UNSUPPORTED;
        if (m.equals("application/x-tar")) return TAR;
        if (Arrays.asList("application/zip", "application/x-zip-compressed", "application/java-archive", "application/vnd.android.package-archive").contains(m)) return ZIP;
        if (m.equals("application/pdf")) return PDF;
        if (m.startsWith("image/")) return IMAGE;
        if (m.equals("text/markdown")) return MARKDOWN;
        if (Arrays.asList("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet", "application/vnd.oasis.opendocument.presentation").contains(m)) return OFFICE;
        if (m.startsWith("text/") || Arrays.asList("application/json", "application/xml", "application/javascript", "application/x-javascript", "application/x-yaml").contains(m) || m.endsWith("+json") || m.endsWith("+xml")) return TEXT;
        return UNSUPPORTED;
    }

    public boolean isText() { return this == TEXT || this == MARKDOWN || this == HTML_SOURCE || this == SVG_SOURCE; }
    public String archiveKind() { return this == ZIP ? "zip" : this == TAR ? "tar" : this == TGZ ? "tgz" : null; }
}
