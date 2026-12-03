package cn.jianapp;

import android.util.JsonReader;
import android.util.JsonToken;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Declarative personal module v1. All operations are implemented by the host. */
final class PersonalModule {
    static final int MAX_BYTES = 24 * 1024;
    static final int MAX_TEXT = 4096;
    static final int MAX_NUMBER = 40;
    private static final int MAX_RESULT = 8192;
    private static final MathContext MATH = MathContext.DECIMAL128;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Map<String, Unit> UNITS = new LinkedHashMap<>();
    static {
        addUnits("length", "mm", "0.001", "cm", "0.01", "m", "1", "km", "1000", "in", "0.0254", "ft", "0.3048");
        addUnits("mass", "mg", "0.001", "g", "1", "kg", "1000", "lb", "453.59237");
        addUnits("time", "s", "1", "min", "60", "h", "3600", "day", "86400");
    }

    private static void addUnits(String group, String... pairs) {
        for (int i = 0; i < pairs.length; i += 2) UNITS.put(pairs[i], new Unit(group, pairs[i + 1]));
    }

    static final class Field {
        final String id, label;
        final boolean numeric;

        Field(String id, String label, boolean numeric) {
            this.id = id;
            this.label = label;
            this.numeric = numeric;
        }
    }

    static final class InputError extends Exception {
        final String fieldId;

        InputError(String fieldId, String message) {
            super(message);
            this.fieldId = fieldId;
        }
    }

    private static final class Unit {
        final String group;
        final BigDecimal factor;

        Unit(String group, String factor) {
            this.group = group;
            this.factor = new BigDecimal(factor);
        }
    }

    final String id, name, description;
    final int version;
    final List<Field> fields;
    private final String operation, from, to;

    private PersonalModule(String id, String name, String description, int version, List<Field> fields,
                           String operation, String from, String to) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.version = version;
        this.fields = fields;
        this.operation = operation;
        this.from = from;
        this.to = to;
    }

    static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (n > limit - result.size()) throw new IOException("文件过大，模块 JSON 最大 24 KiB。");
            result.write(buffer, 0, n);
        }
        return result.toByteArray();
    }

    static PersonalModule parse(byte[] data) throws IOException {
        if (data.length > MAX_BYTES) throw new IOException("模块 JSON 最大 24 KiB。");
        String json;
        try {
            json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString();
        } catch (IOException invalidUtf8) {
            throw new IOException("文件必须使用 UTF-8 编码。", invalidUtf8);
        }
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            return parse(reader);
        } catch (IllegalStateException | android.util.MalformedJsonException malformed) {
            throw new IOException("JSON 结构不正确，请按模块制作说明检查。", malformed);
        }
    }

    private static PersonalModule parse(JsonReader reader) throws IOException {
        String id = null, name = null, description = "";
        int schema = 0, version = 0;
        List<Field> fields = null;
        Map<String, String> action = null;
        Set<String> keys = new HashSet<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String key = nextKey(reader, keys);
            switch (key) {
                case "schema": schema = integer(reader, key); break;
                case "id": id = text(reader, key, 48); break;
                case "name": name = text(reader, key, 40); break;
                case "description": description = text(reader, key, 160); break;
                case "version": version = integer(reader, key); break;
                case "fields": fields = fields(reader); break;
                case "action": action = strings(reader, "op", "from", "to"); break;
                default: throw error("包含不支持的模块字段。");
            }
        }
        reader.endObject();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw error("一个文件只能包含一个模块。");
        if (schema != 1) throw error("只支持 schema 为 1 的自制模块。");
        if (id == null || !validId(id)) throw error("id 格式不正确，需以 user. 开头。");
        if (name == null || name.isEmpty()) throw error("请填写 name 模块名称。");
        if (version < 1 || version > 999999) throw error("version 必须是 1 到 999999 的整数。");
        if (fields == null || fields.isEmpty() || action == null) throw error("模块缺少 fields 或 action。");
        String op = action.get("op"), from = action.get("from"), to = action.get("to");
        if (op == null) throw error("action 缺少 op。");
        switch (op) {
            case "trim": case "upper": case "lower": case "count":
                requireFields(fields, 1, false); break;
            case "replace": requireFields(fields, 3, false); break;
            case "add": case "subtract": case "multiply": case "divide": case "percent_off":
                requireFields(fields, 2, true); break;
            case "convert":
                requireFields(fields, 1, true);
                if (from == null || to == null || !UNITS.containsKey(from) || !UNITS.containsKey(to)
                        || !UNITS.get(from).group.equals(UNITS.get(to).group)) {
                    throw error("换算的 from 和 to 必须是同一类别的受支持单位。");
                }
                break;
            default: throw error("不支持 action 中的操作。");
        }
        if (!op.equals("convert") && (from != null || to != null)) throw error("只有 convert 能使用 from 和 to。");
        return new PersonalModule(id, name, description, version, fields, op, from, to);
    }

    static boolean validId(String id) {
        return id != null && id.matches("user\\.[a-z][a-z0-9_]{0,42}");
    }

    private static List<Field> fields(JsonReader reader) throws IOException {
        List<Field> fields = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        reader.beginArray();
        while (reader.hasNext()) {
            if (fields.size() == 3) throw error("一个模块最多有 3 个输入框。");
            Map<String, String> values = strings(reader, "id", "label", "type");
            String id = values.get("id"), label = values.get("label"), type = values.get("type");
            if (id == null || !id.matches("[a-z][a-z0-9_]{0,23}") || !ids.add(id)) {
                throw error("输入框 id 格式不正确或重复。");
            }
            if (label == null || label.isEmpty()) throw error("输入框缺少 label。");
            if (!"text".equals(type) && !"number".equals(type)) throw error("输入框 type 只能是 text 或 number。");
            fields.add(new Field(id, label, "number".equals(type)));
        }
        reader.endArray();
        return Collections.unmodifiableList(fields);
    }

    private static Map<String, String> strings(JsonReader reader, String... allowed) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        Set<String> keys = new HashSet<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String key = nextKey(reader, keys);
            if (!Arrays.asList(allowed).contains(key)) throw error("输入框或动作包含不支持的字段。");
            result.put(key, text(reader, key, 32));
        }
        reader.endObject();
        return result;
    }

    private static String nextKey(JsonReader reader, Set<String> keys) throws IOException {
        String key = reader.nextName();
        if (!keys.add(key)) throw error("JSON 中有重复字段。");
        return key;
    }

    private static String text(JsonReader reader, String key, int max) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw error(key + " 必须是字符串。");
        String raw = reader.nextString();
        if (raw.length() > max || raw.codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE
                || c == 0x2028 || c == 0x2029)) {
            throw error(key + " 太长或含不可用字符。");
        }
        return trim(raw);
    }

    private static int integer(JsonReader reader, String key) throws IOException {
        if (reader.peek() != JsonToken.NUMBER) throw error(key + " 必须是整数。");
        String raw = reader.nextString();
        if (!raw.matches("0|[1-9][0-9]{0,5}")) throw error(key + " 必须是 0 到 999999 的整数。");
        return Integer.parseInt(raw);
    }

    private static void requireFields(List<Field> fields, int count, boolean numeric) throws IOException {
        if (fields.size() != count) throw error("此动作需要 " + count + " 个输入框。");
        for (Field field : fields) {
            if (field.numeric != numeric) throw error("输入框类型与动作不匹配。");
        }
    }

    private static IOException error(String message) { return new IOException(message); }

    String run(List<String> values) throws InputError {
        if (values.size() != fields.size()) throw new IllegalArgumentException("Wrong field count");
        for (int i = 0; i < fields.size(); i++) {
            int limit = fields.get(i).numeric ? MAX_NUMBER : MAX_TEXT;
            if (values.get(i).length() > limit) throw invalid(i, "输入超出长度限制。");
        }
        String first = values.get(0);
        switch (operation) {
            case "trim": return trim(first);
            case "upper": return bounded(first.toUpperCase(Locale.ROOT));
            case "lower": return bounded(first.toLowerCase(Locale.ROOT));
            case "count": return Integer.toString(first.codePointCount(0, first.length()));
            case "replace": return replace(first, values.get(1), values.get(2));
        }
        BigDecimal a = decimal(first, 0);
        if (operation.equals("convert")) {
            return display(a.multiply(UNITS.get(from).factor).divide(UNITS.get(to).factor, MATH)) + " " + to;
        }
        BigDecimal b = decimal(values.get(1), 1);
        switch (operation) {
            case "add": return display(a.add(b, MATH));
            case "subtract": return display(a.subtract(b, MATH));
            case "multiply": return display(a.multiply(b, MATH));
            case "divide":
                if (b.signum() == 0) throw invalid(1, "除数不能为 0。");
                return display(a.divide(b, MATH));
            case "percent_off":
                if (b.signum() < 0 || b.compareTo(HUNDRED) > 0) throw invalid(1, "减价百分比应在 0 到 100 之间。");
                return display(a.multiply(HUNDRED.subtract(b)).movePointLeft(2).round(MATH));
            default: throw new IllegalStateException("Unknown operation");
        }
    }

    private BigDecimal decimal(String value, int index) throws InputError {
        String clean = trim(value);
        if (!clean.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")) {
            throw invalid(index, "请输入数字，小数用英文句点。");
        }
        return new BigDecimal(clean);
    }

    private String replace(String source, String needle, String replacement) throws InputError {
        if (needle.isEmpty()) throw invalid(1, "查找内容不能为空。");
        StringBuilder result = new StringBuilder();
        int start = 0;
        for (int match = source.indexOf(needle); match != -1; match = source.indexOf(needle, start)) {
            if (result.length() + match - start + replacement.length() > MAX_RESULT) throw resultTooLong();
            result.append(source, start, match).append(replacement);
            start = match + needle.length();
        }
        if (result.length() + source.length() - start > MAX_RESULT) throw resultTooLong();
        return result.append(source, start, source.length()).toString();
    }

    private InputError invalid(int index, String message) { return new InputError(fields.get(index).id, message); }

    private static InputError resultTooLong() { return new InputError(null, "结果太长，请缩短输入后重试。"); }

    private static String bounded(String result) throws InputError {
        if (result.length() > MAX_RESULT) throw resultTooLong();
        return result;
    }

    private static String display(BigDecimal number) { return number.stripTrailingZeros().toPlainString(); }

    private static String trim(String value) {
        int first = 0, last = value.length();
        while (first < last && space(value.charAt(first))) first++;
        while (last > first && space(value.charAt(last - 1))) last--;
        return value.substring(first, last);
    }

    private static boolean space(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
}
