package cn.jianapp.contract.android;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import cn.jianapp.contract.Capability;
import cn.jianapp.contract.ErrorCode;
import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.RequestValidator;
import cn.jianapp.contract.Response;
import cn.jianapp.contract.TaskSnapshot;
import cn.jianapp.contract.TaskState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Wire codec for the v1 Activity gateway.
 *
 * Only platform primitive values are transported. In particular, caller identity,
 * backend task ids, custom Parcelables, callbacks and component names are never read
 * from the request/response Bundles.
 */
public final class IntentCodec {
    private static final int MAX_CAPABILITIES = 128;
    private static final int MAX_REQUEST_ID = 128;
    private static final int MAX_CAPABILITY_ID = 128;
    private static final int MAX_MESSAGE = 2048;
    private static final int MAX_INPUT = 16 * 1024;
    private static final int MAX_MIME = 255;
    private static final int MAX_PARAMETER_COUNT = 16;
    private static final int MAX_PARAMETER_BYTES = 24 * 1024;
    private static final Pattern REQUEST_ID =
            Pattern.compile("[A-Za-z0-9._-]{1,128}");
    private static final Pattern CAPABILITY_ID =
            Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*){1,3}");
    private static final Set<String> REQUEST_KEYS = unmodifiable(
            "protocolMin", "protocolMax", "requestId", "method", "capabilityId",
            "taskId", "input", "mimeType", "parameters");
    private static final Set<String> RESPONSE_KEYS = unmodifiable(
            "protocolVersion", "requestId", "errorCode", "message", "capabilities", "task");
    private static final Set<String> TASK_KEYS = unmodifiable(
            "taskId", "requestId", "capabilityId", "state", "progress", "errorCode",
            "message", "result", "createdAt", "updatedAt");
    private static final Set<String> CAPABILITY_KEYS = unmodifiable(
            "id", "moduleId", "moduleVersion", "protocolMin", "protocolMax",
            "available", "unavailableReason", "inputSchemes", "mimeTypes",
            "supportsCancellation");

    private IntentCodec() {}

    /** Raised when a caller sends structurally unsafe or unsupported wire data. */
    public static final class ProtocolException extends IllegalArgumentException {
        public final ErrorCode errorCode;

        public ProtocolException(ErrorCode errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public ProtocolException(ErrorCode errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
        }
    }

    public static Intent encodeRequest(Request request) {
        if (request != null && request.resources != null) fail("Typed resources are not part of v1");
        validateRequest(request);
        Bundle values = new Bundle();
        values.putInt("protocolMin", request.protocolMin);
        values.putInt("protocolMax", request.protocolMax);
        values.putString("requestId", request.requestId);
        values.putString("method", request.method);
        putOptional(values, "capabilityId", request.capabilityId);
        putOptional(values, "taskId", request.taskId);
        putOptional(values, "input", request.input);
        putOptional(values, "mimeType", request.mimeType);
        if (request.parameters != null && !request.parameters.isEmpty()) {
            Bundle parameters = new Bundle();
            for (Map.Entry<String, String> entry : request.parameters.entrySet()) {
                parameters.putString(entry.getKey(), entry.getValue());
            }
            values.putBundle("parameters", parameters);
        }

        Intent intent = new Intent(Protocol.ACTION);
        intent.setComponent(new ComponentName(Protocol.HOST_PACKAGE, Protocol.GATEWAY_ACTIVITY));
        intent.putExtra(Protocol.REQUEST_EXTRA, values);
        attachContentUri(intent, request.input, "capability-input");
        return intent;
    }

    public static Request decodeRequest(Intent intent) {
        try {
            return decodeRequestUnchecked(intent);
        } catch (ProtocolException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ProtocolException(ErrorCode.INVALID_REQUEST,
                    "Malformed request wire data", e);
        }
    }

    private static Request decodeRequestUnchecked(Intent intent) {
        if (intent == null) fail("Missing request Intent");
        requireExactComponent(intent);
        Bundle extras = intent.getExtras();
        if (extras == null || !extras.keySet().equals(unmodifiable(Protocol.REQUEST_EXTRA))) {
            fail("Unexpected request Intent extras");
        }
        Bundle values = requireBundle(extras.get(Protocol.REQUEST_EXTRA), "request");
        requireKeys(values, REQUEST_KEYS, "request");

        int min = requireInt(values, "protocolMin");
        int max = requireInt(values, "protocolMax");
        String requestId = requireString(values, "requestId", MAX_REQUEST_ID);
        String method = requireString(values, "method", 64);
        String capabilityId = optionalString(values, "capabilityId", MAX_CAPABILITY_ID);
        String taskId = optionalString(values, "taskId", 64);
        String input = optionalString(values, "input", MAX_INPUT);
        String mimeType = optionalString(values, "mimeType", MAX_MIME);
        Map<String, String> parameters = readParameters(values.get("parameters"));

        Request request = new Request(min, max, requestId, method, capabilityId, taskId,
                input, mimeType, parameters);
        validateRequest(request);
        validateRequestUri(intent, request);
        return request;
    }

    public static Intent encodeResponse(Response response) {
        if (response == null) fail("Missing response");
        Bundle values = new Bundle();
        values.putInt("protocolVersion", response.protocolVersion);
        putOptional(values, "requestId", response.requestId);
        values.putString("errorCode", response.errorCode == null
                ? ErrorCode.INTERNAL_ERROR.name() : response.errorCode.name());
        values.putString("message", safeMessage(response.message));
        if (!response.capabilities.isEmpty()) {
            ArrayList<Bundle> capabilities = new ArrayList<>();
            for (Capability capability : response.capabilities) {
                capabilities.add(encodeCapability(capability));
            }
            values.putParcelableArrayList("capabilities", capabilities);
        }
        if (response.task != null) values.putBundle("task", encodeTask(response.task));

        Intent intent = new Intent();
        intent.putExtra(Protocol.RESPONSE_EXTRA, values);
        String outputUri = response.task == null ? null : response.task.result.get("uri");
        attachContentUri(intent, outputUri, "capability-result");
        return intent;
    }

    public static Response decodeResponse(Intent intent) {
        try {
            return decodeResponseUnchecked(intent);
        } catch (ProtocolException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ProtocolException(ErrorCode.INVALID_REQUEST,
                    "Malformed response wire data", e);
        }
    }

    private static Response decodeResponseUnchecked(Intent intent) {
        if (intent == null) fail("Missing response Intent");
        Bundle extras = intent.getExtras();
        if (extras == null || !extras.keySet().equals(unmodifiable(Protocol.RESPONSE_EXTRA))) {
            fail("Unexpected response Intent extras");
        }
        Bundle values = requireBundle(extras.get(Protocol.RESPONSE_EXTRA), "response");
        requireKeys(values, RESPONSE_KEYS, "response");

        int version = requireInt(values, "protocolVersion");
        if (version < 0 || version > Protocol.MAX_VERSION) {
            fail("Unsupported response protocol version");
        }
        String requestId = optionalString(values, "requestId", MAX_REQUEST_ID);
        ErrorCode errorCode;
        try {
            errorCode = ErrorCode.valueOf(requireString(values, "errorCode", 32));
        } catch (IllegalArgumentException e) {
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Unknown response error code", e);
        }
        String message = optionalString(values, "message", MAX_MESSAGE);
        List<Capability> capabilities = decodeCapabilities(values.get("capabilities"));
        TaskSnapshot task = values.containsKey("task")
                ? decodeTask(requireBundle(values.get("task"), "task")) : null;
        Response response = new Response(version, requestId, errorCode, message, capabilities, task);
        validateResponseUri(intent, response);
        return response;
    }

    private static Bundle encodeCapability(Capability capability) {
        if (capability == null) fail("Null capability");
        validateCapability(capability);
        Bundle bundle = new Bundle();
        bundle.putString("id", capability.id);
        bundle.putString("moduleId", capability.moduleId);
        bundle.putLong("moduleVersion", capability.moduleVersion);
        bundle.putInt("protocolMin", capability.protocolMin);
        bundle.putInt("protocolMax", capability.protocolMax);
        bundle.putBoolean("available", capability.available);
        bundle.putString("unavailableReason", safeMessage(capability.unavailableReason));
        bundle.putStringArrayList("inputSchemes", new ArrayList<>(capability.inputSchemes));
        bundle.putStringArrayList("mimeTypes", new ArrayList<>(capability.mimeTypes));
        bundle.putBoolean("supportsCancellation", capability.supportsCancellation);
        return bundle;
    }

    private static List<Capability> decodeCapabilities(Object raw) {
        if (raw == null) return Collections.emptyList();
        if (!(raw instanceof ArrayList) || ((ArrayList<?>) raw).size() > MAX_CAPABILITIES) {
            fail("Invalid capabilities");
        }
        List<Capability> result = new ArrayList<>();
        for (Object item : (ArrayList<?>) raw) {
            if (!(item instanceof Bundle)) fail("Capability must be a Bundle");
            Bundle bundle = (Bundle) item;
            requireKeys(bundle, CAPABILITY_KEYS, "capability");
            Capability capability;
            try {
                capability = new Capability(
                        requireString(bundle, "id", MAX_CAPABILITY_ID),
                        requireString(bundle, "moduleId", 128),
                        requireLong(bundle, "moduleVersion"),
                        requireInt(bundle, "protocolMin"),
                        requireInt(bundle, "protocolMax"),
                        requireBoolean(bundle, "available"),
                        optionalString(bundle, "unavailableReason", MAX_MESSAGE),
                        requireStringList(bundle, "inputSchemes", 16),
                        requireStringList(bundle, "mimeTypes", 128),
                        requireBoolean(bundle, "supportsCancellation"));
            } catch (IllegalArgumentException e) {
                throw new ProtocolException(ErrorCode.INVALID_REQUEST,
                        "Invalid capability declaration", e);
            }
            validateCapability(capability);
            result.add(capability);
        }
        return result;
    }

    private static Bundle encodeTask(TaskSnapshot task) {
        validateTask(task);
        Bundle bundle = new Bundle();
        bundle.putString("taskId", task.taskId);
        bundle.putString("requestId", task.requestId);
        bundle.putString("capabilityId", task.capabilityId);
        bundle.putString("state", task.state.name());
        bundle.putInt("progress", task.progress);
        bundle.putString("errorCode", task.errorCode.name());
        bundle.putString("message", safeMessage(task.message));
        if (!task.result.isEmpty()) {
            Bundle result = new Bundle();
            for (Map.Entry<String, String> entry : task.result.entrySet()) {
                result.putString(entry.getKey(), entry.getValue());
            }
            bundle.putBundle("result", result);
        }
        bundle.putLong("createdAt", task.createdAt);
        bundle.putLong("updatedAt", task.updatedAt);
        return bundle;
    }

    private static TaskSnapshot decodeTask(Bundle bundle) {
        requireKeys(bundle, TASK_KEYS, "task");
        try {
            String taskId = requireString(bundle, "taskId", 64);
            String requestId = requireString(bundle, "requestId", MAX_REQUEST_ID);
            String capabilityId = requireString(bundle, "capabilityId", MAX_CAPABILITY_ID);
            TaskState state = TaskState.valueOf(requireString(bundle, "state", 16));
            int progress = requireInt(bundle, "progress");
            ErrorCode error = ErrorCode.valueOf(requireString(bundle, "errorCode", 32));
            String message = optionalString(bundle, "message", MAX_MESSAGE);
            Map<String, String> result = readParameters(bundle.get("result"));
            long created = requireLong(bundle, "createdAt");
            long updated = requireLong(bundle, "updatedAt");
            TaskSnapshot task = new TaskSnapshot(taskId, requestId, capabilityId, null, null,
                    state, progress, error, message, null, result, created, updated);
            validateTask(task);
            return task;
        } catch (IllegalArgumentException e) {
            if (e instanceof ProtocolException) throw e;
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Invalid task", e);
        }
    }

    private static void validateRequest(Request request) {
        if (request == null) fail("Missing request");
        if (request.protocolMin < 1 || request.protocolMax < request.protocolMin) {
            fail("Invalid protocol range");
        }
        if (!isRequestId(request.requestId)) fail("Invalid requestId");
        if (request.method == null) fail("Missing method");
        switch (request.method) {
            case Protocol.LIST:
                requireAbsent(request.capabilityId, request.taskId, request.input,
                        request.mimeType, request.parameters, "list");
                break;
            case Protocol.GET:
                requireCapability(request.capabilityId);
                requireAbsent(request.taskId, request.input, request.mimeType,
                        request.parameters, "get");
                break;
            case Protocol.START:
                requireCapability(request.capabilityId);
                requireInput(request.input);
                validateMime(request.mimeType);
                validateParameters(request.parameters);
                if (request.taskId != null) fail("start cannot carry taskId");
                break;
            case Protocol.STATUS:
            case Protocol.CANCEL:
                requireCapability(request.capabilityId);
                validateTaskId(request.taskId);
                requireAbsent(request.input, request.mimeType, request.parameters, "task request");
                break;
            default:
                fail("Unknown method");
        }
    }

    private static void validateRequestUri(Intent intent, Request request) {
        String input = request.input;
        boolean isContent = input != null && input.startsWith("content:");
        if (Protocol.START.equals(request.method) && isContent) {
            requireReadGrant(intent);
            requireSingleClip(intent, input);
            if (intent.getData() == null || !input.equals(intent.getData().toString())) {
                fail("Content URI must match Intent data");
            }
        } else if (intent.getData() != null || intent.getClipData() != null
                || hasUriGrantFlags(intent.getFlags())) {
            fail("Unexpected URI grant");
        }
    }

    private static void validateResponseUri(Intent intent, Response response) {
        String output = response.task == null ? null : response.task.result.get("uri");
        boolean isContent = output != null && output.startsWith("content:");
        if (isContent) {
            requireReadGrant(intent);
            requireSingleClip(intent, output);
            if (intent.getData() == null || !output.equals(intent.getData().toString())) {
                fail("Result URI must match Intent data");
            }
        } else if (intent.getData() != null || intent.getClipData() != null
                || hasUriGrantFlags(intent.getFlags())) {
            fail("Unexpected result URI grant");
        }
    }

    private static void attachContentUri(Intent intent, String value, String label) {
        if (value == null || !value.startsWith("content:")) return;
        Uri uri;
        try {
            uri = Uri.parse(value);
        } catch (RuntimeException e) {
            throw new ProtocolException(ErrorCode.INVALID_INPUT, "Invalid content URI", e);
        }
        if (uri.getScheme() == null || !"content".equals(uri.getScheme())
                || uri.getAuthority() == null || uri.getAuthority().isEmpty()) {
            throw new ProtocolException(ErrorCode.INVALID_INPUT, "Invalid content URI");
        }
        intent.setData(uri);
        intent.setClipData(ClipData.newRawUri(label, uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static void requireExactComponent(Intent intent) {
        if (!Protocol.ACTION.equals(intent.getAction())) fail("Unexpected action");
        ComponentName component = intent.getComponent();
        if (component == null || !Protocol.HOST_PACKAGE.equals(component.getPackageName())
                || !Protocol.GATEWAY_ACTIVITY.equals(component.getClassName())) {
            fail("Request must use the explicit gateway component");
        }
        if (intent.getSelector() != null) fail("Intent selectors are not supported");
    }

    private static void requireReadGrant(Intent intent) {
        int flags = intent.getFlags();
        if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0
                || (flags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0
                || (flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0
                || (flags & Intent.FLAG_GRANT_PREFIX_URI_PERMISSION) != 0) {
            fail("Exactly read URI permission is required");
        }
    }

    private static void requireSingleClip(Intent intent, String expected) {
        ClipData clip = intent.getClipData();
        if (clip == null || clip.getItemCount() != 1) fail("Exactly one URI is allowed");
        ClipData.Item item = clip.getItemAt(0);
        if (item.getUri() == null || item.getText() != null
                || item.getHtmlText() != null || item.getIntent() != null
                || !expected.equals(item.getUri().toString())) {
            fail("ClipData URI does not match request");
        }
    }

    private static void validateCapability(Capability capability) {
        if (capability.id == null || capability.id.length() > MAX_CAPABILITY_ID
                || !CAPABILITY_ID.matcher(capability.id).matches()
                || capability.moduleId == null || capability.moduleId.isEmpty()
                || capability.moduleVersion < 0 || capability.protocolMin < 1
                || capability.protocolMax < capability.protocolMin) {
            fail("Invalid capability declaration");
        }
        if (capability.inputSchemes.size() > 16 || capability.mimeTypes.size() > 128
                || capability.unavailableReason.length() > MAX_MESSAGE) {
            fail("Capability declaration is too large");
        }
    }

    private static void validateTask(TaskSnapshot task) {
        if (task.taskId == null || task.taskId.isEmpty() || task.taskId.length() > 64
                || task.requestId == null || !isRequestId(task.requestId)
                || task.capabilityId == null
                || !CAPABILITY_ID.matcher(task.capabilityId).matches()
                || task.state == null || task.progress < -1 || task.progress > 100
                || task.errorCode == null || task.createdAt < 0 || task.updatedAt < 0) {
            fail("Invalid task");
        }
        try {
            UUID.fromString(task.taskId);
        } catch (IllegalArgumentException e) {
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Invalid taskId", e);
        }
        if ((task.state == TaskState.FAILED) == (task.errorCode == ErrorCode.OK)) {
            fail("Task state and error code disagree");
        }
        if (!RequestValidator.validResult(task.result)) {
            fail("Invalid task result");
        }
        if (task.result.containsKey("uri")) {
            String uri = task.result.get("uri");
            if (uri == null || !uri.startsWith("content:")) {
                fail("Task result URI must be a content URI");
            }
            Uri parsed = Uri.parse(uri);
            if (!"content".equals(parsed.getScheme()) || parsed.getAuthority() == null
                    || parsed.getAuthority().isEmpty() || parsed.getUserInfo() != null
                    || parsed.getFragment() != null) {
                fail("Invalid task result URI");
            }
        }
    }

    private static Map<String, String> readParameters(Object raw) {
        if (raw == null) return Collections.emptyMap();
        if (!(raw instanceof Bundle)) fail("Parameters must be a Bundle");
        Bundle bundle = (Bundle) raw;
        if (bundle.size() > MAX_PARAMETER_COUNT) fail("Too many parameters");
        Map<String, String> values = new LinkedHashMap<>();
        int total = 0;
        for (String key : bundle.keySet()) {
            if (key == null || key.isEmpty() || key.length() > 64 || !bundle.containsKey(key)) {
                fail("Invalid parameter key");
            }
            Object value = bundle.get(key);
            if (!(value instanceof String)) fail("Parameter values must be strings");
            String text = (String) value;
            validateParameterText(text);
            total += key.length() + text.length();
            if (total > MAX_PARAMETER_BYTES) fail("Parameters are too large");
            values.put(key, text);
        }
        return values;
    }

    private static void validateParameters(Map<String, String> parameters) {
        if (parameters == null) return;
        if (parameters.size() > MAX_PARAMETER_COUNT) fail("Too many parameters");
        int total = 0;
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isEmpty()
                    || entry.getKey().length() > 64) fail("Invalid parameter key");
            if (entry.getValue() == null) fail("Null parameter value");
            validateParameterText(entry.getValue());
            total += entry.getKey().length() + entry.getValue().length();
        }
        if (total > MAX_PARAMETER_BYTES) fail("Parameters are too large");
    }

    private static void validateParameterText(String value) {
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            fail("Parameter values cannot contain line breaks");
        }
    }

    private static void validateMime(String mime) {
        if (mime == null) return;
        if (mime.isEmpty() || mime.length() > MAX_MIME
                || mime.indexOf('*') >= 0 || mime.indexOf('\r') >= 0 || mime.indexOf('\n') >= 0) {
            fail("Invalid MIME type");
        }
    }

    private static void requireInput(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_INPUT) {
            fail("Invalid input");
        }
        if (input.startsWith("content:")) {
            Uri uri = Uri.parse(input);
            if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null
                    || uri.getAuthority().isEmpty()) fail("Invalid content URI");
            return;
        }
        if (input.startsWith("http://") || input.startsWith("https://")) {
            Uri uri = Uri.parse(input);
            if (uri.getHost() == null || uri.getUserInfo() != null) fail("Invalid HTTP URL");
            return;
        }
        fail("Only content or HTTP(S) input is allowed");
    }

    private static void requireCapability(String capabilityId) {
        if (capabilityId == null || !CAPABILITY_ID.matcher(capabilityId).matches()) {
            fail("Invalid capabilityId");
        }
    }

    private static void requireAbsent(String... values) {
        for (String value : values) if (value != null) fail("Unexpected request field");
    }

    private static void requireAbsent(String a, String b, String c, String d,
                                      Map<String, String> e, String context) {
        if (a != null || b != null || c != null || d != null
                || (e != null && !e.isEmpty())) fail("Unexpected field for " + context);
    }

    private static void requireAbsent(String a, String b, String c,
                                      Map<String, String> d, String context) {
        if (a != null || b != null || c != null
                || (d != null && !d.isEmpty())) fail("Unexpected field for " + context);
    }

    private static void requireAbsent(String a, String b, Map<String, String> c,
                                      String context) {
        if (a != null || b != null
                || (c != null && !c.isEmpty())) fail("Unexpected field for " + context);
    }

    private static void validateTaskId(String taskId) {
        if (taskId == null || taskId.length() != 36) fail("Invalid taskId");
        try {
            UUID.fromString(taskId);
        } catch (IllegalArgumentException e) {
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Invalid taskId", e);
        }
    }

    private static boolean isRequestId(String value) {
        return value != null && REQUEST_ID.matcher(value).matches();
    }

    private static Bundle requireBundle(Object value, String label) {
        if (!(value instanceof Bundle)) fail("Missing or invalid " + label);
        return (Bundle) value;
    }

    private static void requireKeys(Bundle bundle, Set<String> allowed, String label) {
        for (String key : bundle.keySet()) {
            if (!allowed.contains(key)) fail("Unknown " + label + " field");
        }
    }

    private static int requireInt(Bundle bundle, String key) {
        if (!bundle.containsKey(key)) fail("Missing " + key);
        try {
            Object value = bundle.get(key);
            if (!(value instanceof Integer)) fail("Invalid " + key);
            return ((Integer) value).intValue();
        } catch (RuntimeException e) {
            if (e instanceof ProtocolException) throw e;
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Invalid " + key, e);
        }
    }

    private static long requireLong(Bundle bundle, String key) {
        if (!bundle.containsKey(key)) fail("Missing " + key);
        try {
            Object value = bundle.get(key);
            if (!(value instanceof Long)) fail("Invalid " + key);
            return ((Long) value).longValue();
        } catch (RuntimeException e) {
            if (e instanceof ProtocolException) throw e;
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Invalid " + key, e);
        }
    }

    private static boolean requireBoolean(Bundle bundle, String key) {
        if (!bundle.containsKey(key)) fail("Missing " + key);
        try {
            Object value = bundle.get(key);
            if (!(value instanceof Boolean)) fail("Invalid " + key);
            return ((Boolean) value).booleanValue();
        } catch (RuntimeException e) {
            if (e instanceof ProtocolException) throw e;
            throw new ProtocolException(ErrorCode.INVALID_REQUEST, "Invalid " + key, e);
        }
    }

    private static String requireString(Bundle bundle, String key, int max) {
        String value = optionalString(bundle, key, max);
        if (value == null) fail("Missing " + key);
        return value;
    }

    private static String optionalString(Bundle bundle, String key, int max) {
        if (!bundle.containsKey(key)) return null;
        Object raw = bundle.get(key);
        if (!(raw instanceof String)) fail("Invalid " + key);
        String value = (String) raw;
        if (value.length() > max) fail("Field is too long");
        return value;
    }

    private static List<String> requireStringList(Bundle bundle, String key, int max) {
        if (!bundle.containsKey(key)) fail("Missing " + key);
        Object raw = bundle.get(key);
        if (!(raw instanceof List) || ((List<?>) raw).size() > max) {
            fail("Invalid " + key);
        }
        List<String> result = new ArrayList<>();
        for (Object item : (List<?>) raw) {
            if (!(item instanceof String) || ((String) item).length() > 255) {
                fail("Invalid " + key);
            }
            result.add((String) item);
        }
        return result;
    }

    private static void putOptional(Bundle bundle, String key, String value) {
        if (value != null) bundle.putString(key, value);
    }

    private static String safeMessage(String value) {
        if (value == null) return "";
        return value.length() > MAX_MESSAGE ? value.substring(0, MAX_MESSAGE) : value;
    }

    private static void fail(String message) {
        throw new ProtocolException(ErrorCode.INVALID_REQUEST, message);
    }

    private static boolean hasUriGrantFlags(int flags) {
        int mask = Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        return (flags & mask) != 0;
    }

    private static Set<String> unmodifiable(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }
}
