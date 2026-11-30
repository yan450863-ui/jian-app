package cn.jianapp.downloader.core;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

public final class DownloadFileNames {
    private static final Set<String> RESERVED = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    private DownloadFileNames() {}

    static String filename(String contentDisposition, URI finalUri) {
        String candidate = contentDisposition == null
                ? null
                : dispositionFilename(contentDisposition);
        if (candidate == null || candidate.isBlank()) {
            candidate = uriFilename(finalUri);
        }
        return sanitize(candidate);
    }

    /** Optional suggestion; never report the download.bin fallback or a bare endpoint as a match. */
    public static String suggestion(String disposition, URI uri) {
        String header = disposition == null ? null : dispositionFilename(disposition);
        if (header != null && !header.isBlank()) {
            String cleaned = sanitize(header);
            if (!cleaned.equals("download.bin") || header.trim().equals("download.bin")) return cleaned;
        }
        String path = uriFilename(uri);
        if (path == null || !path.matches("(?s).+\\.[\\p{L}\\p{N}]{1,12}")) return null;
        return sanitize(path);
    }

    static String mime(String contentType, String filename) {
        String value = contentType == null ? "" : contentType;
        int semicolon = value.indexOf(';');
        if (semicolon >= 0) {
            value = value.substring(0, semicolon);
        }
        value = value.trim().toLowerCase(Locale.ROOT);
        if (value.matches("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")) {
            return value;
        }
        String guessed = filename == null ? null : URLConnection.guessContentTypeFromName(filename);
        return guessed == null ? "application/octet-stream" : guessed;
    }

    static String dispositionFilename(String header) {
        String extended = parameter(header, "filename*");
        if (extended != null) {
            String decoded = decodeExtended(extended);
            if (decoded != null && !decoded.isBlank()) {
                return decoded;
            }
        }
        String ordinary = parameter(header, "filename");
        return ordinary == null ? null : unquote(ordinary);
    }

    static String sanitize(String raw) {
        String name = raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC);
        name = name.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        StringBuilder clean = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f
                    || Character.getType(c) == Character.FORMAT
                    || "<>:\"/\\|?*".indexOf(c) >= 0) {
                clean.append('_');
            } else {
                clean.append(c);
            }
        }
        name = clean.toString().strip();
        while (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1).stripTrailing();
        }
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            name = "download.bin";
        }
        int dot = name.indexOf('.');
        String stem = dot < 0 ? name : name.substring(0, dot);
        if (RESERVED.contains(stem.toUpperCase(Locale.ROOT))) {
            name = "_" + name;
        }
        return limit(name, 120);
    }

    private static String uriFilename(URI uri) {
        if (uri == null) {
            return null;
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty() || path.endsWith("/")) {
            return null;
        }
        int slash = path.lastIndexOf('/');
        String encoded = slash >= 0 ? path.substring(slash + 1) : path;
        return percentDecode(encoded, StandardCharsets.UTF_8);
    }

    private static String parameter(String header, String wanted) {
        int index = 0;
        while (index < header.length()) {
            while (index < header.length()
                    && (header.charAt(index) == ';' || Character.isWhitespace(header.charAt(index)))) {
                index++;
            }
            int nameStart = index;
            while (index < header.length()
                    && header.charAt(index) != '=' && header.charAt(index) != ';') {
                index++;
            }
            String name = header.substring(nameStart, index).trim();
            if (index >= header.length() || header.charAt(index) == ';') {
                continue;
            }
            index++;
            while (index < header.length() && Character.isWhitespace(header.charAt(index))) {
                index++;
            }
            StringBuilder value = new StringBuilder();
            if (index < header.length() && header.charAt(index) == '"') {
                index++;
                boolean escaped = false;
                while (index < header.length()) {
                    char c = header.charAt(index++);
                    if (escaped) {
                        value.append(c);
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        break;
                    } else {
                        value.append(c);
                    }
                }
            } else {
                while (index < header.length() && header.charAt(index) != ';') {
                    value.append(header.charAt(index++));
                }
            }
            if (name.equalsIgnoreCase(wanted)) {
                return value.toString().trim();
            }
            while (index < header.length() && header.charAt(index) != ';') {
                index++;
            }
        }
        return null;
    }

    private static String decodeExtended(String value) {
        String input = unquote(value);
        int first = input.indexOf('\'');
        int second = first < 0 ? -1 : input.indexOf('\'', first + 1);
        if (first <= 0 || second < first + 1) {
            return null;
        }
        String charsetName = input.substring(0, first);
        Charset charset;
        try {
            charset = Charset.forName(charsetName);
        } catch (RuntimeException e) {
            charset = StandardCharsets.UTF_8;
        }
        return percentDecode(input.substring(second + 1), charset);
    }

    private static String percentDecode(String value, Charset charset) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < value.length()) {
                int high = Character.digit(value.charAt(i + 1), 16);
                int low = Character.digit(value.charAt(i + 2), 16);
                if (high >= 0 && low >= 0) {
                    bytes.write((high << 4) | low);
                    i += 2;
                    continue;
                }
            }
            byte[] encoded = String.valueOf(c).getBytes(charset);
            bytes.write(encoded, 0, encoded.length);
        }
        return new String(bytes.toByteArray(), charset);
    }

    private static String unquote(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String limit(String name, int maxCodeUnits) {
        if (name.length() <= maxCodeUnits) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 && name.length() - dot <= 16 ? name.substring(dot) : "";
        int stemLength = Math.max(1, maxCodeUnits - extension.length());
        int end = Math.min(name.length() - extension.length(), stemLength);
        if (end > 0 && Character.isHighSurrogate(name.charAt(end - 1))) {
            end--;
        }
        return name.substring(0, Math.max(1, end)) + extension;
    }
}
