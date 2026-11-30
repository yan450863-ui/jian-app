// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import cn.jianapp.contract.*;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.*;

/** Strict, bounded JSON made of primitive values; caller identity is never part of this wire. */
public final class AutomationCodec {
    private AutomationCodec() {}

    public static final class Call {
        public final String requestId, method, capabilityId, taskId;
        public final Map<String, Object> arguments;
        private Call(String id, String method, String capability, String task, Map<String, Object> arguments) {
            requestId = id; this.method = method; capabilityId = capability; taskId = task;
            this.arguments = arguments;
        }
    }

    public static Intent request(String requestId, String method, String capabilityId,
                                 String taskId, Map<String, ?> arguments) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", 1); body.put("requestId", requestId); body.put("method", method);
        if (capabilityId != null) body.put("capabilityId", capabilityId);
        if (taskId != null) body.put("taskId", taskId);
        if (arguments != null) body.put("arguments", arguments);
        String json = json(body);
        Call call = parseCall(json);
        Intent result = new Intent(AutomationProtocol.ACTION).setComponent(
                new ComponentName(Protocol.HOST_PACKAGE, AutomationProtocol.COMPONENT));
        result.putExtra(AutomationProtocol.REQUEST_JSON, json);
        String input = input(call);
        if (AutomationProtocol.BIND_RESOURCE.equals(call.method)) {
            String uri = (String) call.arguments.get("uri"); attachRead(result, uri);
            result.setFlags(bindingFlags(call));
        } else if (input != null && "content".equalsIgnoreCase(Uri.parse(input).getScheme())) attachRead(result, input);
        return result;
    }

    public static Call decode(Intent intent) {
        ComponentName component = intent == null ? null : intent.getComponent();
        if (intent == null || !AutomationProtocol.ACTION.equals(intent.getAction()) || component == null
                || !Protocol.HOST_PACKAGE.equals(component.getPackageName())
                || !AutomationProtocol.COMPONENT.equals(component.getClassName())
                || intent.getSelector() != null) throw invalid();
        Bundle extras = intent.getExtras();
        if (extras == null || extras.size() != 1 || !(extras.get(AutomationProtocol.REQUEST_JSON) instanceof String)) throw invalid();
        Call call = parseCall(extras.getString(AutomationProtocol.REQUEST_JSON));
        int grants = intent.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        String input = input(call);
        if (AutomationProtocol.BIND_RESOURCE.equals(call.method)) input = (String) call.arguments.get("uri");
        if (input != null && "content".equalsIgnoreCase(Uri.parse(input).getScheme())) {
            ClipData clip = intent.getClipData();
            if (grants != (AutomationProtocol.BIND_RESOURCE.equals(call.method) ? bindingFlags(call) : Intent.FLAG_GRANT_READ_URI_PERMISSION) || intent.getData() == null
                    || !input.equals(intent.getData().toString()) || clip == null || clip.getItemCount() != 1) throw invalid();
            ClipData.Item item = clip.getItemAt(0);
            if (item.getUri() == null || !input.equals(item.getUri().toString()) || item.getText() != null
                    || item.getHtmlText() != null || item.getIntent() != null) throw invalid();
        } else if (grants != 0 || intent.getData() != null || intent.getClipData() != null) throw invalid();
        return call;
    }

    public static Call parseCall(String json) {
        Map<String, Object> body = parseObject(json, AutomationProtocol.MAX_REQUEST_CHARS);
        if (!(body.get("version") instanceof Long) || ((Long) body.get("version")) != 1L) throw invalid();
        String id = string(body, "requestId", true), method = string(body, "method", true);
        if (!id.matches("[A-Za-z0-9_.-]{1,128}")) throw invalid();
        String capability = string(body, "capabilityId", false), task = string(body, "taskId", false);
        Set<String> keys = new HashSet<>(Arrays.asList("version", "requestId", "method"));
        Map<String, Object> arguments = Collections.emptyMap();
        switch (method) {
            case AutomationProtocol.LIST: break;
            case AutomationProtocol.AUTHORIZE:
                keys.add("capabilityId"); requireCapability(capability); break;
            case AutomationProtocol.CALL:
            case AutomationProtocol.BIND_RESOURCE:
                keys.add("capabilityId"); keys.add("arguments"); requireCapability(capability);
                if (!(body.get("arguments") instanceof Map<?, ?>)) throw invalid();
                @SuppressWarnings("unchecked") Map<String, Object> values = (Map<String, Object>) body.get("arguments");
                arguments = values;
                if (AutomationProtocol.BIND_RESOURCE.equals(method)) {
                    if (!arguments.keySet().equals(new HashSet<>(Arrays.asList("uri", "role"))) || !(arguments.get("uri") instanceof String)
                            || !(arguments.get("role") instanceof String)) throw invalid();
                    String uri = (String) arguments.get("uri"), role = (String) arguments.get("role");
                    new ResourceSet(Collections.singletonList(uri), null, null);
                    if (!ResourceTools.SOURCE.equals(role) && !ResourceTools.TARGET.equals(role)) throw invalid();
                    if (ResourceTools.TARGET.equals(role) && !android.provider.DocumentsContract.isTreeUri(Uri.parse(uri))) throw invalid();
                }
                break;
            case AutomationProtocol.STATUS:
            case AutomationProtocol.CANCEL:
                keys.add("capabilityId"); keys.add("taskId"); requireCapability(capability);
                if (task == null || !task.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) throw invalid();
                break;
            default: throw invalid();
        }
        if (!keys.equals(body.keySet())) throw invalid();
        return new Call(id, method, capability, task, Collections.unmodifiableMap(arguments));
    }

    private static void requireCapability(String value) {
        if (value == null || value.length() > 128 || !value.matches("[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*){1,3}")) throw invalid();
    }

    private static String input(Call call) {
        Object input = call.arguments.get("input");
        return input instanceof String ? (String) input : null;
    }
    private static int bindingFlags(Call call) {
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
        if (ResourceTools.TARGET.equals(call.arguments.get("role"))) flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if (android.provider.DocumentsContract.isTreeUri(Uri.parse((String) call.arguments.get("uri")))) flags |= Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        return flags;
    }

    private static String string(Map<String, Object> body, String key, boolean required) {
        Object value = body.get(key);
        if (!body.containsKey(key) && !required) return null;
        if (!(value instanceof String)) throw invalid();
        return (String) value;
    }

    public static Map<String, Object> parseObject(String value, int limit) {
        if (value == null || value.length() > limit) throw invalid();
        try (JsonReader reader = new JsonReader(new StringReader(value))) {
            reader.setLenient(false);
            Object result = read(reader, 0, new int[]{0});
            if (!(result instanceof Map<?, ?>) || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            @SuppressWarnings("unchecked") Map<String, Object> object = (Map<String, Object>) result;
            return object;
        } catch (IOException | IllegalStateException failure) { throw invalid(); }
    }

    private static Object read(JsonReader reader, int depth, int[] count) throws IOException {
        if (depth > 12 || ++count[0] > 16000) throw invalid();
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                Map<String, Object> object = new LinkedHashMap<>(); reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.length() > 128 || object.containsKey(key)) throw invalid();
                    object.put(key, read(reader, depth + 1, count));
                }
                reader.endObject(); return object;
            case BEGIN_ARRAY:
                List<Object> list = new ArrayList<>(); reader.beginArray();
                while (reader.hasNext()) list.add(read(reader, depth + 1, count));
                reader.endArray(); return list;
            case STRING: return reader.nextString();
            case BOOLEAN: return reader.nextBoolean();
            case NUMBER:
                String number = reader.nextString();
                if (!number.matches("-?(0|[1-9][0-9]{0,18})")) throw invalid();
                try { return Long.parseLong(number); } catch (NumberFormatException invalid) { throw invalid(); }
            case NULL: reader.nextNull(); return null;
            default: throw invalid();
        }
    }

    public static String json(Object value) {
        try {
            StringWriter out = new StringWriter();
            try (JsonWriter writer = new JsonWriter(out)) { write(writer, value, 0); }
            String result = out.toString();
            if (result.length() > AutomationProtocol.MAX_RESPONSE_CHARS) throw invalid();
            return result;
        } catch (IOException impossible) { throw new IllegalArgumentException("Invalid JSON value"); }
    }

    private static void write(JsonWriter writer, Object value, int depth) throws IOException {
        if (depth > 12) throw invalid();
        if (value == null) writer.nullValue();
        else if (value instanceof String) writer.value((String) value);
        else if (value instanceof Boolean) writer.value((Boolean) value);
        else if (value instanceof Number) writer.value((Number) value);
        else if (value instanceof Map<?, ?>) {
            writer.beginObject();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (!(entry.getKey() instanceof String)) throw invalid();
                writer.name((String) entry.getKey()); write(writer, entry.getValue(), depth + 1);
            }
            writer.endObject();
        } else if (value instanceof Iterable<?>) {
            writer.beginArray(); for (Object item : (Iterable<?>) value) write(writer, item, depth + 1); writer.endArray();
        } else throw invalid();
    }

    public static Map<String, Object> envelope(String requestId, String code, String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", 1); result.put("requestId", requestId); result.put("code", code); result.put("message", message);
        return result;
    }

    public static Map<String, Object> response(Response response) {
        Map<String, Object> result = envelope(response.requestId, response.errorCode.name(), response.message);
        if (response.task != null) {
            TaskSnapshot task = response.task;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("taskId", task.taskId); item.put("requestId", task.requestId); item.put("capabilityId", task.capabilityId);
            item.put("state", task.state.name()); item.put("progress", task.progress); item.put("errorCode", task.errorCode.name());
            item.put("message", task.message); item.put("result", task.result);
            item.put("createdAt", task.createdAt); item.put("updatedAt", task.updatedAt);
            result.put("task", item);
        }
        return result;
    }

    public static Intent result(Map<String, Object> response, String outputUri) {
        Intent result = new Intent().putExtra(AutomationProtocol.RESPONSE_JSON, json(response));
        if (outputUri != null) {
            if (!RequestValidator.validResult(Collections.singletonMap("uri", outputUri))) throw invalid();
            attachRead(result, outputUri);
        }
        return result;
    }

    private static void attachRead(Intent intent, String uri) {
        intent.setData(Uri.parse(uri)); intent.setClipData(ClipData.newRawUri("文件", Uri.parse(uri)));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid automation message"); }
}
