package cn.jianapp.viewer.core;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.PushbackReader;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Sequential decoding; only eight 16K-character pages are retained. No whole-file buffer. */
public final class TextPager implements Closeable {
    public static final int PAGE_CHARS = 16 * 1024, CACHE_PAGES = 8;
    private final PushbackReader reader;
    private final List<String> pages = new ArrayList<>();
    private int first, position = -1;
    private boolean eof;
    public final String encoding;

    public TextPager(InputStream input) throws IOException {
        PushbackInputStream stream = new PushbackInputStream(input, 3);
        byte[] prefix = new byte[3];
        int count = 0, value;
        while (count < 3 && (value = stream.read()) != -1) prefix[count++] = (byte) value;
        Charset charset = StandardCharsets.UTF_8;
        int bom = 0;
        if (count >= 3 && (prefix[0] & 255) == 239 && (prefix[1] & 255) == 187 && (prefix[2] & 255) == 191) bom = 3;
        else if (count >= 2 && (prefix[0] & 255) == 255 && (prefix[1] & 255) == 254) { charset = StandardCharsets.UTF_16LE; bom = 2; }
        else if (count >= 2 && (prefix[0] & 255) == 254 && (prefix[1] & 255) == 255) { charset = StandardCharsets.UTF_16BE; bom = 2; }
        if (count > bom) stream.unread(prefix, bom, count - bom);
        reader = new PushbackReader(new InputStreamReader(stream, charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)), 2);
        encoding = charset.name();
    }

    public String next() throws IOException {
        if (position + 1 < first + pages.size()) return pages.get(++position - first);
        if (eof) return current();
        StringBuilder page = new StringBuilder(PAGE_CHARS + 1);
        char[] chunk = new char[2048];
        while (page.length() < PAGE_CHARS) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("读取已取消");
            int n = reader.read(chunk, 0, Math.min(chunk.length, PAGE_CHARS - page.length()));
            if (n == -1) { eof = true; break; }
            for (int i = 0; i < n; i++) if (chunk[i] == 0) throw new BinaryFileException();
            page.append(chunk, 0, n);
        }
        // Do not split a Unicode surrogate pair at the page edge.
        if (page.length() > 0 && Character.isHighSurrogate(page.charAt(page.length() - 1))) {
            int low = reader.read();
            if (low != -1) page.append((char) low); else eof = true;
        }
        if (!eof) { int peek = reader.read(); if (peek == -1) eof = true; else reader.unread(peek); }
        int controls = 0;
        for (int i = 0; i < page.length(); i++) {
            char c = page.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r' && c != '\f') controls++;
        }
        if (controls > Math.max(2, page.length() / 20)) throw new BinaryFileException();
        if (pages.size() == CACHE_PAGES) { pages.remove(0); first++; }
        pages.add(page.toString()); position = first + pages.size() - 1;
        return current();
    }

    public String previous() { if (canPrevious()) position--; return current(); }
    public String current() { return position < first ? "" : pages.get(position - first); }
    public boolean canPrevious() { return position > first; }
    public boolean canNext() { return position + 1 < first + pages.size() || !eof; }
    public int pageNumber() { return position + 1; }
    public int firstCachedPage() { return first + 1; }
    @Override public void close() throws IOException { reader.close(); pages.clear(); }

    public static final class BinaryFileException extends IOException {
        private static final long serialVersionUID = 1L;
        public BinaryFileException() { super("此文件包含二进制内容，无法作为文本读取。"); }
    }
}
