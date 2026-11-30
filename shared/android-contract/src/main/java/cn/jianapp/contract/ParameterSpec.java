// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A bounded v1 string parameter. The same declaration validates calls and describes tools. */
public final class ParameterSpec {
    public enum Kind { TEXT, FILE_NAME, HTTP_URL, UNSIGNED_DECIMAL, PACKAGE_NAME, ENUM }

    public final String name;
    public final String description;
    public final Kind kind;
    public final boolean required;
    public final boolean sensitive;
    public final int minLength;
    public final int maxLength;
    public final List<String> choices;

    private ParameterSpec(String name, String description, Kind kind, boolean required,
                          boolean sensitive, int minLength, int maxLength, List<String> choices) {
        if (name == null || !name.matches("[A-Za-z][A-Za-z0-9_]{0,63}")
                || description == null || description.isEmpty() || description.length() > 512
                || RequestValidator.hasControl(description) || minLength < 0
                || maxLength < minLength || maxLength > 24576) {
            throw new IllegalArgumentException("Invalid parameter declaration");
        }
        this.name = name;
        this.description = description;
        this.kind = kind;
        this.required = required;
        this.sensitive = sensitive;
        this.minLength = minLength;
        this.maxLength = maxLength;
        this.choices = Collections.unmodifiableList(new ArrayList<>(choices));
    }

    public static ParameterSpec text(String name, String description, boolean required,
                                     boolean sensitive, int maxLength) {
        return new ParameterSpec(name, description, Kind.TEXT, required, sensitive,
                0, maxLength, Collections.emptyList());
    }

    public static ParameterSpec fileName(String name, String description, boolean required) {
        return new ParameterSpec(name, description, Kind.FILE_NAME, required, false,
                1, 255, Collections.emptyList());
    }
    public static ParameterSpec packageName(String name, String description, boolean required) {
        return new ParameterSpec(name, description, Kind.PACKAGE_NAME, required, false, 1, 255, Collections.emptyList());
    }

    public static ParameterSpec httpUrl(String name, String description, boolean required) {
        return new ParameterSpec(name, description, Kind.HTTP_URL, required, true,
                1, 24576, Collections.emptyList());
    }

    public static ParameterSpec unsignedDecimal(String name, String description,
                                                boolean required, int maxDigits) {
        if (maxDigits < 1 || maxDigits > 18) throw new IllegalArgumentException("Invalid decimal size");
        return new ParameterSpec(name, description, Kind.UNSIGNED_DECIMAL, required, false,
                1, maxDigits, Collections.emptyList());
    }

    public static ParameterSpec choice(String name, String description, boolean required,
                                       List<String> choices) {
        if (choices == null || choices.isEmpty() || choices.size() > 64) {
            throw new IllegalArgumentException("Enum values required");
        }
        int longest = 0;
        java.util.HashSet<String> unique = new java.util.HashSet<>();
        for (String value : choices) {
            if (value == null || value.isEmpty() || value.length() > 256
                    || RequestValidator.hasControl(value) || !unique.add(value)) {
                throw new IllegalArgumentException("Invalid enum value");
            }
            longest = Math.max(longest, value.length());
        }
        return new ParameterSpec(name, description, Kind.ENUM, required, false,
                1, longest, choices);
    }

    public boolean accepts(String value) {
        if (value == null || value.length() < minLength || value.length() > maxLength
                || RequestValidator.hasControl(value)) return false;
        switch (kind) {
            case FILE_NAME:
                return !value.equals(".") && !value.equals("..") && value.indexOf('/') < 0
                        && value.indexOf('\\') < 0 && value.indexOf(':') < 0;
            case HTTP_URL: return RequestValidator.validHttpUrl(value);
            case UNSIGNED_DECIMAL: return value.matches("[0-9]{1," + maxLength + "}");
            case PACKAGE_NAME: return value.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");
            case ENUM: return choices.contains(value);
            default: return true;
        }
    }

    /** JSON-compatible values; transport adapters serialize without another rule table. */
    public Map<String, Object> jsonSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "string");
        schema.put("description", description);
        schema.put("minLength", minLength);
        schema.put("maxLength", maxLength);
        if (sensitive) schema.put("writeOnly", true);
        if (kind == Kind.ENUM) schema.put("enum", choices);
        else if (kind == Kind.UNSIGNED_DECIMAL) schema.put("pattern", "^[0-9]{1," + maxLength + "}$");
        else if (kind == Kind.PACKAGE_NAME) schema.put("pattern", "^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*$");
        else if (kind == Kind.FILE_NAME) schema.put("pattern", "^(?!\\.{1,2}$)[^/\\\\:\\u0000-\\u001f\\u007f]+$");
        else schema.put("pattern", "^[^\\u0000-\\u001f\\u007f]*$");
        if (kind == Kind.HTTP_URL) {
            schema.put("format", "uri");
            schema.put("x-jian-uri-policy", "http-or-https-host-required-no-user-info-valid-port");
        }
        return Collections.unmodifiableMap(schema);
    }
}
