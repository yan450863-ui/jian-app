package cn.jianapp.contract;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

public final class RequestValidator {
    private RequestValidator() {}

    public static boolean validEnvelope(Request request) {
        if (request == null || request.requestId == null
                || !request.requestId.matches("[A-Za-z0-9_.-]{1,128}")
                || request.method == null || request.protocolMin < 1
                || request.protocolMax < request.protocolMin) return false;
        switch (request.method) {
            case Protocol.LIST:
                return empty(request.capabilityId) && empty(request.taskId) && noInput(request);
            case Protocol.GET:
                return validId(request.capabilityId) && empty(request.taskId) && noInput(request);
            case Protocol.START:
                return validId(request.capabilityId) && empty(request.taskId);
            case Protocol.STATUS:
            case Protocol.CANCEL:
                return validId(request.capabilityId) && request.taskId != null
                        && request.taskId.matches("[A-Za-z0-9-]{1,128}") && noInput(request);
            default: return false;
        }
    }

    public static boolean validInput(Request request, Capability capability) {
        if (request != null && capability != null && capability.id.equals(request.capabilityId)
                && capability.specification != null && !capability.specification.requiresInput) {
            return request.input == null && request.mimeType == null && request.resources == null
                    && capability.specification.acceptsParameters(request.parameters);
        }
        if (request != null && capability != null && capability.id.equals(request.capabilityId)
                && capability.specification != null && capability.specification.resources != null) {
            return empty(request.input) && empty(request.mimeType)
                    && capability.specification.resources.accepts(request.resources)
                    && capability.specification.acceptsParameters(request.parameters);
        }
        if (request == null || capability == null || !capability.id.equals(request.capabilityId)
                || request.resources != null
                || request.input == null || request.input.isEmpty() || request.input.length() > 16384
                || hasControl(request.input) || !validMime(request.mimeType)) return false;
        URI uri;
        try { uri = URI.create(request.input); } catch (IllegalArgumentException invalid) { return false; }
        String scheme = uri.getScheme();
        if (scheme == null) return false;
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!capability.inputSchemes.contains(scheme)) return false;
        if ("content".equals(scheme)) {
            if (empty(uri.getRawAuthority()) || uri.getRawUserInfo() != null || uri.getFragment() != null) return false;
        } else if ("http".equals(scheme) || "https".equals(scheme)) {
            if (!validHttpUrl(request.input)) return false;
        } else return false;
        if (!mimeSupported(request.mimeType, capability)) return false;

        return capability.specification != null
                && capability.specification.acceptsParameters(request.parameters);
    }

    public static boolean validStringMap(Map<String, String> values, int maxCount, int maxChars) {
        if (values == null || values.size() > maxCount) return false;
        int length = 0;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getKey().length() > 128) return false;
            length += entry.getKey().length() + entry.getValue().length();
            if (length > maxChars) return false;
        }
        return true;
    }

    public static boolean validResult(Map<String, String> result) {
        if (!validStringMap(result, 8, 24576)) return false;
        for (Map.Entry<String, String> entry : result.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (hasControl(value)) return false;
            if (key.equals("uri")) {
                try {
                    URI uri = URI.create(value);
                    if (!"content".equals(uri.getScheme()) || empty(uri.getRawAuthority())
                            || uri.getRawUserInfo() != null || uri.getFragment() != null) return false;
                } catch (IllegalArgumentException invalid) { return false; }
            } else if (key.equals("mimeType")) {
                if (!validMime(value)) return false;
            } else if (key.equals("fileName")) {
                if (value.length() > 255 || value.contains("/") || value.contains("\\") || value.contains(":")) return false;
            } else return false;
        }
        return true;
    }

    static boolean validHttpUrl(String value) {
        if (hasControl(value)) return false;
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && !empty(uri.getHost()) && uri.getRawUserInfo() == null
                    && uri.getPort() >= -1 && uri.getPort() <= 65535;
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static boolean validMime(String mime) {
        return empty(mime) || (mime.length() <= 127 && mime.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+"));
    }

    private static boolean mimeSupported(String mime, Capability capability) {
        if (empty(mime)) return true;
        for (String supported : capability.mimeTypes) {
            if (supported.equals("*/*") || supported.equalsIgnoreCase(mime)) return true;
            String pattern = supported.toLowerCase(Locale.ROOT);
            String concrete = mime.toLowerCase(Locale.ROOT);
            if (pattern.equals("application/*+json") || pattern.equals("application/*+xml")) {
                String suffix = pattern.substring("application/*".length());
                if (concrete.startsWith("application/") && concrete.endsWith(suffix)
                        && concrete.length() > "application/".length() + suffix.length()) return true;
            }
            if (supported.endsWith("/*") && mime.toLowerCase(Locale.ROOT)
                    .startsWith(supported.substring(0, supported.length() - 1).toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean noInput(Request request) {
        return empty(request.input) && empty(request.mimeType) && request.parameters.isEmpty() && request.resources == null;
    }
    static boolean validId(String id) { return id != null && id.matches("[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*){1,3}") && id.length() <= 128; }
    private static boolean empty(String value) { return value == null || value.isEmpty(); }
    static boolean hasControl(String value) {
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) < 32 || value.charAt(i) == 127) return true;
        return false;
    }
}
