package cn.jianapp.viewer.office;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.ext.DefaultHandler2;

/** Bounded, non-executable Office content preview. No layout, formula or macro engine. */
public final class OfficePreview {
    public static final long MAX_FILE_BYTES = 128L * 1024 * 1024;
    public static final int MAX_ENTRIES = 4096, MAX_XML_BYTES = 8 * 1024 * 1024;
    public static final long MAX_READ_BYTES = 32L * 1024 * 1024, MAX_EXPANDED_BYTES = 256L * 1024 * 1024;
    public static final int MAX_RATIO = 200, MAX_DEPTH = 96, MAX_NODES = 400_000;
    public static final int MAX_TEXT_CHARS = 3_000_000, MAX_SECTIONS = 512, PAGE_CHARS = 16_000;
    private static final int MAX_CELLS = 100_000, MAX_ROWS = 1_048_576, MAX_COLUMNS = 16_384;
    public static final String NOTICE = "内容预览 · 不还原原始排版；图片、图表、批注、宏及嵌入对象不展示，外部资源不加载。";

    private OfficePreview() { }

    public enum Format { DOCX, XLSX, PPTX, ODT, ODS, ODP }

    public static final class Section {
        /** Human-readable page/sheet/slide selector label. */
        public final String label;
        /** Plain text only: never pass it to HTML, a script or a formula evaluator. */
        public final String text;
        public final boolean continuation, hasText;
        private Section(String label, String text, boolean continuation, boolean hasText) {
            this.label = label; this.text = text; this.continuation = continuation; this.hasText = hasText;
        }
    }

    public static final class Document {
        public final Format format;
        public final String notice;
        public final List<Section> sections;
        private Document(Format format, List<Section> sections) {
            this.format = format;
            this.sections = Collections.unmodifiableList(new ArrayList<>(sections));
            this.notice = NOTICE + ((format == Format.XLSX || format == Format.ODS)
                    ? "\n按单元格坐标阅读；公式仅显示已存缓存值或公式文本，不重新计算。日期/金额可能显示原始数值，隐藏行列仍可能出现。"
                    : (format == Format.DOCX || format == Format.ODT)
                    ? "\n内容页按文字分段，并非原文打印页；不包含页眉页脚。"
                    : "\n按文档中的幻灯片顺序显示文字，不包含动画、备注和布局。");
        }
    }

    public static final class PreviewException extends IOException {
        private static final long serialVersionUID = 1L;
        public final String code;
        private PreviewException(String code, String message) { super(message); this.code = code; }
        private PreviewException(String code, String message, Throwable cause) { super(message, cause); this.code = code; }
    }

    /** Pure metadata detection. Actual container/type validation happens in open(). */
    public static boolean supports(String name, String mime) { return detect(name, mime) != null; }

    public static Format detect(String name, String mime) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (Format format : Format.values()) if (lower.endsWith("." + format.name().toLowerCase(Locale.ROOT))) return format;
        String type = mime == null ? "" : mime.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        switch (type) {
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document": return Format.DOCX;
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": return Format.XLSX;
            case "application/vnd.openxmlformats-officedocument.presentationml.presentation": return Format.PPTX;
            case "application/vnd.oasis.opendocument.text": return Format.ODT;
            case "application/vnd.oasis.opendocument.spreadsheet": return Format.ODS;
            case "application/vnd.oasis.opendocument.presentation": return Format.ODP;
            default: return null;
        }
    }

    /** Worker-thread operation; the caller owns and later deletes the private cached file. */
    public static Document open(File cachedFile, String displayName, String mime) throws IOException {
        Format format = detect(displayName, mime);
        if (format == null) throw error("UNSUPPORTED_OFFICE_FORMAT", "此格式尚不支持内容预览，请转为 PDF 或使用系统其他应用打开。");
        if (cachedFile == null || !cachedFile.isFile() || cachedFile.length() == 0) throw invalid("办公文档为空或不可读取。");
        if (cachedFile.length() > MAX_FILE_BYTES) throw limit("文档超过 128 MiB，已停止预览。");
        checkCancelled();
        try (Package pkg = new Package(cachedFile)) {
            Output output = new Output();
            switch (format) {
                case DOCX: readDocx(pkg, pkg.mainPart(format), output); break;
                case XLSX: readXlsx(pkg, pkg.mainPart(format), output); break;
                case PPTX: readPptx(pkg, pkg.mainPart(format), output); break;
                default: readOdf(pkg, format, output); break;
            }
            if (output.sections.isEmpty()) output.placeholder("内容页 1", "（没有可显示的正文文字；文档可能仅含图片或其他对象。）");
            return new Document(format, output.sections);
        } catch (PreviewException e) { throw e; }
        catch (IOException | RuntimeException e) { throw new PreviewException("CORRUPT_OFFICE_DOCUMENT", "文档损坏、已加密或使用了不支持的容器结构。", e); }
    }

    private static PreviewException error(String code, String text) { return new PreviewException(code, text); }
    private static PreviewException invalid(String text) { return error("INVALID_OFFICE_PACKAGE", text); }
    private static PreviewException limit(String text) { return error("LIMIT_EXCEEDED", text); }
    private static void checkCancelled() throws PreviewException {
        if (Thread.currentThread().isInterrupted()) throw error("CANCELLED", "文档预览已取消。");
    }

    private static final class Output {
        final List<Section> sections = new ArrayList<>();
        int chars, cells;
        void count(int count) throws PreviewException {
            chars += count;
            if (chars > MAX_TEXT_CHARS) throw limit("提取文字超过 300 万字符，已停止预览。");
        }
        void cell() throws PreviewException { if (++cells > MAX_CELLS) throw limit("单元格超过 10 万个，已停止预览。"); }
        void placeholder(String label, String message) throws PreviewException {
            if (sections.size() >= MAX_SECTIONS) throw limit("内容分段超过 512 个，已停止预览。");
            sections.add(new Section(safeLabel(label), message, false, false));
        }
        void add(String label, String text) throws PreviewException {
            String value = text.trim();
            if (value.isEmpty()) { placeholder(label, "（无可显示文字）"); return; }
            int pages = (value.length() + PAGE_CHARS - 1) / PAGE_CHARS;
            int offset = 0, page = 0;
            while (offset < value.length()) {
                if (sections.size() >= MAX_SECTIONS) throw limit("内容页/工作表/幻灯片分段超过 512 个，已停止预览。");
                int end = Math.min(offset + PAGE_CHARS, value.length());
                if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;
                sections.add(new Section(safeLabel(label + (pages > 1 ? " · 内容段 " + (++page) : "")), value.substring(offset, end), offset != 0, true));
                offset = end;
            }
        }
    }

    private static final class TextBuffer {
        final StringBuilder value = new StringBuilder();
        final Output output;
        TextBuffer(Output output) { this.output = output; }
        void append(String s) throws SAXException {
            try { output.count(s.length()); value.append(s); }
            catch (PreviewException e) { throw new SAXException(e); }
        }
        void newline() throws SAXException { if (value.length() > 0 && value.charAt(value.length() - 1) != '\n') append("\n"); }
        void flush(String label) throws SAXException {
            try { output.add(label, value.toString()); value.setLength(0); }
            catch (PreviewException e) { throw new SAXException(e); }
        }
    }

    private static final class Relationship {
        final String type, part;
        final boolean external;
        Relationship(String type, String part, boolean external) { this.type = type; this.part = part; this.external = external; }
    }

    private static final class Package implements AutoCloseable {
        final ZipFile zip;
        final Map<String, ZipEntry> entries = new HashMap<>();
        long readBytes;
        int nodes;
        Package(File file) throws IOException {
            zip = new ZipFile(file);
            try {
                if (zip.size() > MAX_ENTRIES) throw limit("ZIP 条目超过 4096 个，已停止预览。");
                long expanded = 0;
                Set<String> names = new HashSet<>();
                Enumeration<? extends ZipEntry> source = zip.entries();
                while (source.hasMoreElements()) {
                    checkCancelled();
                    ZipEntry entry = source.nextElement();
                    String name = validateEntry(entry.getName());
                    if (!names.add(name.toLowerCase(Locale.ROOT))) throw invalid("ZIP 存在重复或大小写冲突的路径。");
                    long size = entry.getSize(), compressed = entry.getCompressedSize();
                    if (size < 0 || compressed < 0 || compressed > file.length()) throw invalid("ZIP 条目大小无效。");
                    if (size > MAX_EXPANDED_BYTES || (expanded += size) > MAX_EXPANDED_BYTES) throw limit("文档声明展开量超过 256 MiB。");
                    if (size > 0 && (compressed == 0 || size > compressed * MAX_RATIO)) throw limit("文档压缩比过高，已停止预览。");
                    if (entry.isDirectory() && size != 0) throw invalid("ZIP 目录条目包含异常内容。");
                    entries.put(name, entry);
                }
            } catch (IOException | RuntimeException e) { zip.close(); throw e; }
        }
        byte[] read(String name, int max) throws IOException {
            checkCancelled();
            ZipEntry entry = entries.get(name);
            if (entry == null || entry.isDirectory()) throw invalid("文档缺少必要的内容部件：" + name);
            if (entry.getSize() > max) throw limit("单个内容部件超过读取上限：" + name);
            CRC32 crc = new CRC32();
            try (InputStream in = zip.getInputStream(entry); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    checkCancelled();
                    if (out.size() + count > max || (readBytes += count) > MAX_READ_BYTES) throw limit("内容实际读取量超过安全上限。");
                    out.write(buffer, 0, count); crc.update(buffer, 0, count);
                }
                if (out.size() != entry.getSize() || crc.getValue() != entry.getCrc()) throw invalid("文档内容长度或 CRC 校验失败。");
                return out.toByteArray();
            }
        }
        void xml(String name, Xml handler) throws IOException {
            byte[] bytes = read(name, MAX_XML_BYTES);
            try {
                SAXParserFactory factory = SAXParserFactory.newInstance();
                factory.setNamespaceAware(true); factory.setValidating(false);
                XMLReader reader = factory.newSAXParser().getXMLReader();
                // Android Expat does not implement disallow-doctype-decl. LexicalHandler is
                // mandatory: startDTD throws before any declaration or entity is processed.
                tryFeature(reader, "http://xml.org/sax/features/external-general-entities", false);
                tryFeature(reader, "http://xml.org/sax/features/external-parameter-entities", false);
                tryFeature(reader, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
                handler.pkg = this;
                reader.setContentHandler(handler); reader.setEntityResolver(handler); reader.setErrorHandler(handler);
                try { reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler); }
                catch (SAXException e) { throw error("UNSAFE_XML", "当前 XML 解析器无法安全禁用 DTD，已停止预览。"); }
                reader.parse(new InputSource(new ByteArrayInputStream(bytes)));
            } catch (PreviewException e) { throw e; }
            catch (Exception e) {
                Throwable cause = e;
                for (int i = 0; cause != null && i < 12; i++, cause = cause.getCause()) if (cause instanceof PreviewException) throw (PreviewException) cause;
                throw new PreviewException("CORRUPT_OFFICE_DOCUMENT", "文档 XML 损坏或包含不允许的声明。", e);
            }
        }
        Map<String, Relationship> relationships(String part) throws IOException {
            String path = part.isEmpty() ? "_rels/.rels" : parent(part) + "_rels/" + basename(part) + ".rels";
            Map<String, Relationship> result = new LinkedHashMap<>();
            xml(path, new Xml() {
                @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                    if (relNs(ns) && local.equals("Relationship")) {
                        String id = attr(attrs, "Id"), type = attr(attrs, "Type"), target = attr(attrs, "Target");
                        boolean external = "External".equals(attr(attrs, "TargetMode"));
                        if (id.isEmpty() || type.isEmpty() || target.isEmpty() || result.containsKey(id)) fail(invalid("文档关系标识缺失或重复。"));
                        String resolved = "";
                        if (!external) try { resolved = resolve(part, target); } catch (PreviewException e) { fail(e); }
                        result.put(id, new Relationship(type, resolved, external));
                    }
                }
            });
            return result;
        }
        String mainPart(Format format) throws IOException {
            String main = null;
            for (Relationship rel : relationships("").values()) if (relation(rel.type, "officeDocument")) {
                if (rel.external || main != null) throw invalid("主文档关系无效或指向外部资源。");
                main = rel.part;
            }
            if (main == null) throw invalid("找不到主文档关系。");
            String expected = format == Format.DOCX ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
                    : format == Format.XLSX ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"
                    : "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml";
            final String target = main;
            final boolean[] match = {false};
            xml("[Content_Types].xml", new Xml() {
                @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                    if (ns.equals("http://schemas.openxmlformats.org/package/2006/content-types") && local.equals("Override")
                            && attr(attrs, "PartName").equals("/" + target)) {
                        if (match[0] || !attr(attrs, "ContentType").equals(expected)) fail(invalid("文档内容类型与所选格式不符；宏启用格式不在此预览范围内。"));
                        match[0] = true;
                    }
                }
            });
            if (!match[0]) throw invalid("主文档没有匹配的内容类型声明。");
            return main;
        }
        @Override public void close() throws IOException { zip.close(); }
    }

    private static void tryFeature(XMLReader reader, String feature, boolean value) {
        try { reader.setFeature(feature, value); } catch (SAXException ignored) { /* Mandatory lexical guard below. */ }
    }

    private abstract static class Xml extends DefaultHandler2 {
        private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
        private final Map<String, ArrayDeque<String>> namespaces = new HashMap<>();
        private final ArrayDeque<Alternative> alternatives = new ArrayDeque<>();
        private int skippedDepth;
        private String rootNamespace = "";
        Package pkg;
        int depth, textChars;
        private static final class Alternative {
            final int depth;
            boolean selected, fallback;
            Alternative(int depth) { this.depth = depth; }
        }
        @Override public void startPrefixMapping(String prefix, String uri) {
            namespaces.computeIfAbsent(prefix, key -> new ArrayDeque<>()).addLast(uri);
        }
        @Override public void endPrefixMapping(String prefix) {
            ArrayDeque<String> stack = namespaces.get(prefix);
            if (stack != null) { stack.removeLast(); if (stack.isEmpty()) namespaces.remove(prefix); }
        }
        private boolean understands(String requires) {
            if (requires.trim().isEmpty()) return false;
            for (String prefix : requires.trim().split("\\s+")) {
                ArrayDeque<String> stack = namespaces.get(prefix);
                String uri = stack == null ? "" : stack.peekLast();
                // Only namespaces actually consumed by this text preview are understood.
                // Extensions such as w14/a14/p14 must use their fallback representation.
                boolean supported = word(rootNamespace) ? word(uri) : sheet(rootNamespace) ? sheet(uri)
                        : presentation(rootNamespace) && (presentation(uri) || drawing(uri));
                if (!supported) return false;
            }
            return true;
        }
        void start(String ns, String local, Attributes attrs) throws SAXException { }
        void end(String ns, String local) throws SAXException { }
        void text(String value) throws SAXException { }
        static void fail(PreviewException e) throws SAXException { throw new SAXException(e); }
        @Override public final void startElement(String ns, String local, String q, Attributes attrs) throws SAXException {
            try { checkCancelled(); } catch (PreviewException e) { fail(e); }
            if (++depth > MAX_DEPTH || ++pkg.nodes > MAX_NODES || attrs.getLength() > 128) fail(limit("XML 结构超过安全上限。"));
            if (depth == 1) rootNamespace = ns;
            for (int i = 0; i < attrs.getLength(); i++) if (attrs.getValue(i).length() > 65536) fail(limit("XML 属性过长。"));
            if (skippedDepth != 0) return;
            if (MC.equals(ns)) {
                if (local.equals("AlternateContent")) { alternatives.addLast(new Alternative(depth)); return; }
                if (local.equals("Choice") || local.equals("Fallback")) {
                    Alternative alternative = alternatives.peekLast();
                    if (alternative == null || depth != alternative.depth + 1) fail(invalid("兼容内容分支结构无效。"));
                    boolean fallback = local.equals("Fallback");
                    if (alternative.fallback) fail(invalid("兼容内容的 Fallback 必须唯一且位于最后。"));
                    if (fallback) alternative.fallback = true;
                    if (!alternative.selected && (fallback || understands(attr(attrs, "Requires")))) alternative.selected = true;
                    else skippedDepth = depth;
                    return;
                }
            }
            start(ns, local, attrs);
        }
        @Override public final void endElement(String ns, String local, String q) throws SAXException {
            if (skippedDepth != 0) { if (depth == skippedDepth) skippedDepth = 0; }
            else if (MC.equals(ns) && local.equals("AlternateContent")) alternatives.removeLast();
            else if (!(MC.equals(ns) && (local.equals("Choice") || local.equals("Fallback")))) end(ns, local);
            depth--;
        }
        @Override public final void characters(char[] chars, int offset, int count) throws SAXException {
            try { checkCancelled(); } catch (PreviewException e) { fail(e); }
            if ((textChars += count) > MAX_XML_BYTES) fail(limit("XML 文本超过安全上限。"));
            if (skippedDepth == 0) text(new String(chars, offset, count));
        }
        @Override public void startDTD(String name, String publicId, String systemId) throws SAXException { fail(OfficePreview.error("UNSAFE_XML", "文档包含 DTD 或实体声明，已拒绝读取。")); }
        @Override public InputSource resolveEntity(String publicId, String systemId) throws SAXException { fail(OfficePreview.error("UNSAFE_XML", "不允许外部实体。")); return null; }
        @Override public InputSource resolveEntity(String name, String publicId, String base, String systemId) throws SAXException { return resolveEntity(publicId, systemId); }
        @Override public void skippedEntity(String name) throws SAXException { fail(OfficePreview.error("UNSAFE_XML", "文档包含无法安全读取的实体。")); }
        @Override public void error(org.xml.sax.SAXParseException e) throws SAXException { throw e; }
        @Override public void fatalError(org.xml.sax.SAXParseException e) throws SAXException { throw e; }
    }

    private static String validateEntry(String name) throws PreviewException {
        if (name == null || name.isEmpty() || name.length() > 512 || name.startsWith("/") || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0) throw invalid("ZIP 路径不安全。");
        for (int i = 0; i < name.length(); i++) if (Character.isISOControl(name.charAt(i))) throw invalid("ZIP 路径包含控制字符。");
        String path = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        for (String segment : path.split("/", -1)) if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) throw invalid("ZIP 路径包含穿越或空目录。");
        return name;
    }
    private static String resolve(String part, String target) throws PreviewException {
        try {
            URI uri = new URI(target);
            if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) throw invalid("内部关系指向包外资源。");
            String path = uri.getPath();
            if (path == null || path.isEmpty() || path.indexOf('\\') >= 0) throw invalid("文档关系路径无效。");
            String full = path.startsWith("/") ? path.substring(1) : parent(part) + path;
            ArrayDeque<String> segments = new ArrayDeque<>();
            for (String segment : full.split("/", -1)) {
                if (segment.equals("..")) { if (segments.isEmpty()) throw invalid("文档关系越过包根目录。"); segments.removeLast(); }
                else if (!segment.equals(".")) { if (segment.isEmpty()) throw invalid("文档关系包含空路径。"); segments.addLast(segment); }
            }
            return validateEntry(String.join("/", segments));
        } catch (URISyntaxException e) { throw invalid("文档关系 URI 无效。"); }
    }
    private static String parent(String part) { int slash = part.lastIndexOf('/'); return slash < 0 ? "" : part.substring(0, slash + 1); }
    private static String basename(String part) { return part.substring(part.lastIndexOf('/') + 1); }
    private static String safeLabel(String label) {
        String cleaned = label.replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]", " ");
        int end = cleaned.length() > 128 ? 127 : cleaned.length();
        if (end < cleaned.length() && Character.isHighSurrogate(cleaned.charAt(end - 1))) end--;
        return cleaned.substring(0, end) + (end < cleaned.length() ? "…" : "");
    }
    private static String attr(Attributes attrs, String name) { String value = attrs.getValue("", name); return value == null ? "" : value; }
    private static String attr(Attributes attrs, String ns, String name) { String value = attrs.getValue(ns, name); return value == null ? "" : value; }
    private static boolean relNs(String ns) { return ns.equals("http://schemas.openxmlformats.org/package/2006/relationships") || ns.equals("http://purl.oclc.org/ooxml/package/relationships"); }
    private static boolean relation(String type, String tail) { return type.equals("http://schemas.openxmlformats.org/officeDocument/2006/relationships/" + tail) || type.equals("http://purl.oclc.org/ooxml/officeDocument/relationships/" + tail); }
    private static String relId(Attributes attrs) { String id = attr(attrs, "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id"); return id.isEmpty() ? attr(attrs, "http://purl.oclc.org/ooxml/officeDocument/relationships", "id") : id; }
    private static boolean word(String ns) { return ns.equals("http://schemas.openxmlformats.org/wordprocessingml/2006/main") || ns.equals("http://purl.oclc.org/ooxml/wordprocessingml/main"); }
    private static boolean sheet(String ns) { return ns.equals("http://schemas.openxmlformats.org/spreadsheetml/2006/main") || ns.equals("http://purl.oclc.org/ooxml/spreadsheetml/main"); }
    private static boolean presentation(String ns) { return ns.equals("http://schemas.openxmlformats.org/presentationml/2006/main") || ns.equals("http://purl.oclc.org/ooxml/presentationml/main"); }
    private static boolean drawing(String ns) { return ns.equals("http://schemas.openxmlformats.org/drawingml/2006/main") || ns.equals("http://purl.oclc.org/ooxml/drawingml/main"); }
    /** SpreadsheetML ST_Xstring escapes, once only. Never scan decoded output again. */
    private static String spreadsheetString(String encoded) {
        StringBuilder decoded = new StringBuilder(encoded.length());
        for (int i = 0; i < encoded.length();) {
            int value = -1;
            if (i + 6 < encoded.length() && encoded.charAt(i) == '_' && encoded.charAt(i + 1) == 'x' && encoded.charAt(i + 6) == '_') {
                value = 0;
                for (int h = i + 2; h < i + 6; h++) {
                    char c = encoded.charAt(h);
                    int digit = c >= '0' && c <= '9' ? c - '0' : c >= 'A' && c <= 'F' ? c - 'A' + 10 : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1;
                    if (digit < 0) { value = -1; break; }
                    value = value * 16 + digit;
                }
            }
            if (value >= 0) { decoded.append((char) value); i += 7; }
            else decoded.append(encoded.charAt(i++));
        }
        return decoded.toString();
    }
    private static String requiredPart(Map<String, Relationship> relations, String id, String type) throws PreviewException {
        Relationship rel = relations.get(id);
        if (rel == null || rel.external || !relation(rel.type, type)) throw invalid("工作表或幻灯片关系缺失、类型不符或指向外部。");
        return rel.part;
    }

    private static void readDocx(Package pkg, String part, Output output) throws IOException {
        TextBuffer text = new TextBuffer(output);
        pkg.xml(part, new Xml() {
            boolean body, run;
            int ignored;
            @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                if (depth == 1 && (!word(ns) || !local.equals("document"))) fail(invalid("Word 正文根元素无效。"));
                if (!word(ns)) return;
                if (local.equals("body")) body = true;
                if (local.equals("del") || local.equals("moveFrom")) ignored++;
                if (!body || ignored > 0) return;
                if (local.equals("t")) run = true;
                if (local.equals("tab")) text.append("\t");
                if (local.equals("br") || local.equals("cr")) text.newline();
            }
            @Override void text(String value) throws SAXException { if (body && run && ignored == 0) text.append(value); }
            @Override void end(String ns, String local) throws SAXException {
                if (!word(ns)) return;
                if (local.equals("t")) run = false;
                if (body && ignored == 0) {
                    if (local.equals("p") || local.equals("tr")) text.newline();
                    if (local.equals("tc")) text.append("\t");
                }
                if (local.equals("del") || local.equals("moveFrom")) ignored--;
                if (local.equals("body")) body = false;
            }
        });
        output.add("正文内容页", text.value.toString());
    }

    private static void readPptx(Package pkg, String part, Output output) throws IOException {
        Map<String, Relationship> relations = pkg.relationships(part);
        List<String> order = new ArrayList<>();
        pkg.xml(part, new Xml() {
            @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                if (depth == 1 && (!presentation(ns) || !local.equals("presentation"))) fail(invalid("演示文稿根元素无效。"));
                if (presentation(ns) && local.equals("sldId")) {
                    if (order.size() >= MAX_SECTIONS) fail(limit("幻灯片超过 512 张。"));
                    try { order.add(requiredPart(relations, relId(attrs), "slide")); } catch (PreviewException e) { fail(e); }
                }
            }
        });
        int index = 0;
        for (String slide : order) {
            TextBuffer text = new TextBuffer(output);
            pkg.xml(slide, new Xml() {
                boolean run;
                @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                    if (depth == 1 && (!presentation(ns) || !local.equals("sld"))) fail(invalid("幻灯片根元素无效。"));
                    if (drawing(ns)) { if (local.equals("t")) run = true; if (local.equals("br")) text.newline(); }
                }
                @Override void text(String value) throws SAXException { if (run) text.append(value); }
                @Override void end(String ns, String local) throws SAXException {
                    if (drawing(ns)) { if (local.equals("t")) run = false; if (local.equals("p") || local.equals("tr")) text.newline(); if (local.equals("tc")) text.append("\t"); }
                }
            });
            output.add("幻灯片 " + (++index) + " / " + order.size(), text.value.toString());
        }
    }

    private static void readXlsx(Package pkg, String part, Output output) throws IOException {
        Map<String, Relationship> relations = pkg.relationships(part);
        List<String> shared = new ArrayList<>();
        for (Relationship rel : relations.values()) if (relation(rel.type, "sharedStrings")) {
            if (rel.external) throw invalid("共享字符串关系指向外部。");
            pkg.xml(rel.part, new Xml() {
                StringBuilder item, runText;
                boolean run;
                int phonetic;
                @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                    if (!sheet(ns)) return;
                    if (local.equals("si")) { if (shared.size() >= MAX_CELLS) fail(limit("共享字符串超过 10 万条。")); item = new StringBuilder(); }
                    if (local.equals("rPh")) phonetic++;
                    if (local.equals("t")) { run = true; runText = new StringBuilder(); }
                }
                @Override void text(String value) throws SAXException {
                    if (item != null && run && phonetic == 0) { try { output.count(value.length()); } catch (PreviewException e) { fail(e); } runText.append(value); }
                }
                @Override void end(String ns, String local) {
                    if (!sheet(ns)) return;
                    if (local.equals("t")) { if (item != null && runText != null) item.append(spreadsheetString(runText.toString())); run = false; runText = null; }
                    if (local.equals("rPh")) phonetic--;
                    if (local.equals("si")) { shared.add(item.toString()); item = null; }
                }
            });
        }
        List<String> names = new ArrayList<>(), parts = new ArrayList<>();
        pkg.xml(part, new Xml() {
            @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                if (depth == 1 && (!sheet(ns) || !local.equals("workbook"))) fail(invalid("工作簿根元素无效。"));
                if (sheet(ns) && local.equals("sheet")) {
                    if (parts.size() >= MAX_SECTIONS) fail(limit("工作表超过 512 个。"));
                    Relationship rel = relations.get(relId(attrs));
                    if (rel == null || rel.external) fail(invalid("工作表关系缺失或指向外部。"));
                    if (relation(rel.type, "worksheet")) parts.add(rel.part);
                    else if (relation(rel.type, "chartsheet") || relation(rel.type, "dialogsheet") || relation(rel.type, "macrosheet")) parts.add(null);
                    else fail(invalid("工作表关系类型不受支持。"));
                    names.add(spreadsheetString(attr(attrs, "name")));
                }
            }
        });
        for (int index = 0; index < parts.size(); index++) {
            if (parts.get(index) == null) {
                output.placeholder("工作表 " + (index + 1) + "：" + names.get(index), "（此项为图表、对话框或宏工作表，不支持文字内容预览。）");
                continue;
            }
            TextBuffer text = new TextBuffer(output);
            pkg.xml(parts.get(index), new Xml() {
                String address = "", type = "", capture = "";
                StringBuilder value, formula, inline, inlineRun;
                int row, column, phonetic;
                @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                    if (depth == 1 && (!sheet(ns) || !local.equals("worksheet"))) fail(invalid("工作表根元素无效。"));
                    if (!sheet(ns)) return;
                    if (local.equals("row")) { row = positive(attr(attrs, "r"), row + 1, MAX_ROWS); column = 0; }
                    if (local.equals("c")) {
                        if (value != null) fail(invalid("单元格嵌套结构无效。"));
                        address = attr(attrs, "r"); type = attr(attrs, "t");
                        if (address.isEmpty()) address = columnName(++column) + Math.max(1, row);
                        else { int[] position = cellAddress(address); column = position[0]; if (row == 0) row = position[1]; if (row != position[1]) fail(invalid("单元格坐标与所在行不一致。")); }
                        if (column > MAX_COLUMNS) fail(limit("工作表列号超过上限。"));
                        value = new StringBuilder(); formula = new StringBuilder(); inline = new StringBuilder();
                    }
                    if (local.equals("rPh")) phonetic++;
                    if (value != null && (local.equals("v") || local.equals("f") || local.equals("t"))) {
                        capture = local;
                        if (local.equals("t")) inlineRun = new StringBuilder();
                    }
                }
                @Override void text(String s) {
                    if (value == null) return;
                    if (capture.equals("v")) value.append(s);
                    else if (capture.equals("f")) formula.append(s);
                    else if (capture.equals("t") && phonetic == 0) inlineRun.append(s);
                }
                @Override void end(String ns, String local) throws SAXException {
                    if (!sheet(ns)) return;
                    if (local.equals("t") && inlineRun != null) { inline.append(spreadsheetString(inlineRun.toString())); inlineRun = null; }
                    if (local.equals("rPh")) phonetic--;
                    if (local.equals(capture)) capture = "";
                    if (local.equals("c") && value != null) {
                        String result = type.equals("inlineStr") ? inline.toString() : type.equals("str") ? spreadsheetString(value.toString()) : value.toString();
                        if (type.equals("s") && !result.isEmpty()) {
                            int i = nonnegative(result, shared.size() - 1);
                            result = shared.get(i);
                        } else if (type.equals("b") && !result.isEmpty()) result = result.equals("1") ? "TRUE" : "FALSE";
                        if (formula.length() > 0) result = result.isEmpty() ? "=" + formula + "（无缓存值）" : result + "（公式缓存值）";
                        if (!result.isEmpty()) { try { output.cell(); } catch (PreviewException e) { fail(e); } text.append(address + "\t" + result + "\n"); }
                        value = null; capture = "";
                    }
                }
            });
            output.add("工作表 " + (index + 1) + "：" + names.get(index), text.value.toString());
        }
    }

    private static int positive(String text, int fallback, int max) throws SAXException {
        if (text.isEmpty()) { if (fallback < 1 || fallback > max) throw new SAXException(limit("行列或重复计数超过上限。")); return fallback; }
        int value = nonnegative(text, max);
        if (value == 0) throw new SAXException(invalid("行列或重复计数必须为正数。"));
        return value;
    }
    private static int nonnegative(String text, int max) throws SAXException {
        if (text.isEmpty() || text.length() > 10) throw new SAXException(invalid("文档数字索引无效。"));
        long result = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') throw new SAXException(invalid("文档数字索引无效。"));
            result = result * 10 + c - '0';
            if (result > max) throw new SAXException(limit("文档数字索引超出范围。"));
        }
        return (int) result;
    }
    private static int[] cellAddress(String value) throws SAXException {
        int i = 0, column = 0;
        while (i < value.length() && value.charAt(i) >= 'A' && value.charAt(i) <= 'Z') {
            column = column * 26 + value.charAt(i++) - 'A' + 1;
            if (column > MAX_COLUMNS) throw new SAXException(limit("单元格列号超出范围。"));
        }
        if (column == 0 || i == value.length()) throw new SAXException(invalid("单元格坐标无效。"));
        return new int[]{column, positive(value.substring(i), 0, MAX_ROWS)};
    }
    private static String columnName(int column) {
        StringBuilder name = new StringBuilder();
        while (column > 0) { column--; name.append((char) ('A' + column % 26)); column /= 26; }
        return name.reverse().toString();
    }

    private static final String OD_OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";
    private static final String OD_TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    private static final String OD_TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0";
    private static final String OD_DRAW = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0";
    private static final String OD_MANIFEST = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0";
    private static final String OD_PRESENTATION = "urn:oasis:names:tc:opendocument:xmlns:presentation:1.0";

    private static void readOdf(Package pkg, Format format, Output output) throws IOException {
        String type = format == Format.ODT ? "text" : format == Format.ODS ? "spreadsheet" : "presentation";
        String mime = "application/vnd.oasis.opendocument." + type;
        if (!new String(pkg.read("mimetype", 128), java.nio.charset.StandardCharsets.US_ASCII).equals(mime)) throw invalid("OpenDocument 类型与文件格式不符。");
        final boolean[] declared = {false};
        pkg.xml("META-INF/manifest.xml", new Xml() {
            @Override void start(String ns, String local, Attributes attrs) throws SAXException {
                if (!ns.equals(OD_MANIFEST)) return;
                if (local.equals("encryption-data")) fail(OfficePreview.error("ENCRYPTED_DOCUMENT", "加密文档不能进行内容预览，请解密后重新打开。"));
                if (local.equals("file-entry") && attr(attrs, OD_MANIFEST, "full-path").equals("/")) {
                    if (declared[0] || !attr(attrs, OD_MANIFEST, "media-type").equals(mime)) fail(invalid("OpenDocument 清单类型无效。"));
                    declared[0] = true;
                }
            }
        });
        if (!declared[0]) throw invalid("OpenDocument 缺少根类型声明。");
        pkg.xml("content.xml", new OdfXml(format, type, output));
    }

    private static final class OdfXml extends Xml {
        final Format format;
        final String expected;
        final Output output;
        final TextBuffer text;
        final List<Cell> rowCells = new ArrayList<>();
        int bodyDepth, scopeDepth, paragraphDepth, ignoredDepth, ordinal, row, column, rowRepeat, cellRepeat, cellColumn;
        String label = "", fallback = "", formula = "";
        StringBuilder cell;
        OdfXml(Format format, String expected, Output output) { this.format = format; this.expected = expected; this.output = output; text = new TextBuffer(output); }
        @Override void start(String ns, String local, Attributes attrs) throws SAXException {
            if (depth == 1 && (!ns.equals(OD_OFFICE) || !local.equals("document-content"))) fail(invalid("OpenDocument 内容根元素无效。"));
            if (ns.equals(OD_OFFICE) && local.equals(expected)) bodyDepth = depth;
            if (bodyDepth == 0) return;
            if (ignoredDepth != 0) return;
            if ((ns.equals(OD_OFFICE) && local.equals("annotation")) || (ns.equals(OD_PRESENTATION) && local.equals("notes"))
                    || (ns.equals(OD_TEXT) && (local.equals("tracked-changes") || local.equals("note")))) { ignoredDepth = depth; return; }
            if (format == Format.ODS && ns.equals(OD_TABLE) && local.equals("table")) {
                if (scopeDepth != 0) { fail(invalid("嵌套工作表不支持内容预览。")); return; }
                scopeDepth = depth; row = 0; label = "工作表 " + (++ordinal) + "：" + attr(attrs, OD_TABLE, "name");
            }
            if (format == Format.ODP && ns.equals(OD_DRAW) && local.equals("page")) { scopeDepth = depth; label = "幻灯片 " + (++ordinal) + "：" + attr(attrs, OD_DRAW, "name"); }
            if (format != Format.ODT && scopeDepth == 0) return;
            if (format == Format.ODS && ns.equals(OD_TABLE)) {
                if (local.equals("table-row")) { rowRepeat = positive(attr(attrs, OD_TABLE, "number-rows-repeated"), 1, MAX_ROWS); column = 0; rowCells.clear(); if ((long) row + rowRepeat > MAX_ROWS) fail(limit("重复行超过上限。")); }
                if (local.equals("table-cell") || local.equals("covered-table-cell")) {
                    if (cell != null) fail(invalid("嵌套单元格不受支持。"));
                    cellRepeat = positive(attr(attrs, OD_TABLE, "number-columns-repeated"), 1, MAX_COLUMNS);
                    if ((long) column + cellRepeat > MAX_COLUMNS) fail(limit("重复列超过上限。"));
                    cellColumn = column + 1; column += cellRepeat; cell = new StringBuilder();
                    fallback = attr(attrs, OD_OFFICE, "string-value");
                    for (String name : new String[]{"value", "date-value", "time-value", "boolean-value"}) if (fallback.isEmpty()) fallback = attr(attrs, OD_OFFICE, name);
                    formula = attr(attrs, OD_TABLE, "formula");
                }
            }
            if (ns.equals(OD_TEXT)) {
                if (local.equals("p") || local.equals("h")) paragraphDepth++;
                if (paragraphDepth > 0) {
                    if (local.equals("s")) append(String.join("", Collections.nCopies(positive(attr(attrs, OD_TEXT, "c"), 1, 10_000), " ")));
                    if (local.equals("tab")) append("\t");
                    if (local.equals("line-break")) append("\n");
                }
            }
        }
        private void append(String value) throws SAXException {
            if (format == Format.ODS) { if (cell != null) { try { output.count(value.length()); } catch (PreviewException e) { fail(e); } cell.append(value); } }
            else text.append(value);
        }
        @Override void text(String value) throws SAXException { if (bodyDepth > 0 && ignoredDepth == 0 && paragraphDepth > 0 && (format == Format.ODT || scopeDepth > 0)) append(value); }
        @Override void end(String ns, String local) throws SAXException {
            if (ignoredDepth != 0) { if (depth == ignoredDepth) ignoredDepth = 0; return; }
            if (bodyDepth == 0) return;
            if (ns.equals(OD_TEXT) && (local.equals("p") || local.equals("h")) && paragraphDepth > 0) { append("\n"); paragraphDepth--; }
            if (format == Format.ODS && scopeDepth > 0 && ns.equals(OD_TABLE)) {
                if ((local.equals("table-cell") || local.equals("covered-table-cell")) && cell != null) {
                    String value = cell.toString().trim(); if (value.isEmpty()) value = fallback;
                    if (!formula.isEmpty()) value = value.isEmpty() ? formula + "（无缓存值）" : value + "（公式缓存值）";
                    if (!value.isEmpty()) rowCells.add(new Cell(cellColumn, cellRepeat, value));
                    cell = null;
                }
                if (local.equals("table-row")) {
                    // Empty repeated rows advance coordinates without allocating/looping per cell.
                    for (int r = 0; !rowCells.isEmpty() && r < rowRepeat; r++) for (Cell item : rowCells) for (int c = 0; c < item.repeat; c++) {
                        try { checkCancelled(); output.cell(); } catch (PreviewException e) { fail(e); }
                        text.append(columnName(item.column + c) + (row + r + 1) + "\t" + item.text + "\n");
                    }
                    row += rowRepeat;
                }
            }
            if (depth == scopeDepth) { text.flush(label); scopeDepth = 0; }
            if (depth == bodyDepth) { if (format == Format.ODT) text.flush("正文内容页"); bodyDepth = 0; }
        }
    }
    private static final class Cell {
        final int column, repeat;
        final String text;
        Cell(int column, int repeat, String text) { this.column = column; this.repeat = repeat; this.text = text; }
    }
}
