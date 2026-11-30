// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Model-neutral tool descriptions and strict argument conversion. This is not an authorization
 * boundary: the authenticated host still dispatches the returned Request through CapabilityCenter.
 * V1 callers continue to receive the original Intent fields, without these internal descriptions.
 */
public final class CapabilityTools {
    private CapabilityTools() {}

    public static String name(String capabilityId) {
        if (!RequestValidator.validId(capabilityId)) throw new IllegalArgumentException("Invalid capability ID");
        return "jian_" + capabilityId.replace('.', '_');
    }

    public static List<Map<String, Object>> describe(List<Capability> capabilities) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Capability capability : capabilities) {
            if (capability.specification != null && (capability.specification.resources == null || capability.specification.resources.automationReferences)) result.add(describe(capability));
        }
        return Collections.unmodifiableList(result);
    }

    public static Map<String, Object> describe(Capability capability) {
        CapabilitySpec spec = capability.specification;
        if (spec == null || (spec.resources != null && !spec.resources.automationReferences)) throw new IllegalArgumentException("No external tool transport for this capability");
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("type", "string");
        input.put("minLength", 1);
        input.put("maxLength", 16384);
        input.put("format", "uri");
        input.put("pattern", "^[^\\u0000-\\u001f\\u007f]+$");
        input.put("description", "已获授权的输入 URI。允许的 scheme 由 x-jian-inputSchemes 声明；权限由宿主实际核验。");
        input.put("x-jian-inputSchemes", capability.inputSchemes);
        input.put("x-jian-uri-policy", "content-authority-required-no-fragment-or-http-host-required-no-user-info");
        Map<String, Object> mime = new LinkedHashMap<>();
        mime.put("type", "string");
        mime.put("maxLength", 127);
        mime.put("pattern", "^$|^[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+$");
        mime.put("description", "具体 MIME 类型，未知可省略；不能传通配符，须匹配能力支持列表。");
        mime.put("x-jian-supportedMimeTypes", capability.mimeTypes);
        Map<String, Object> properties = new LinkedHashMap<>();
        if (spec.requiresInput) {
            properties.put("input", Collections.unmodifiableMap(input));
            properties.put("mimeType", Collections.unmodifiableMap(mime));
        }
        properties.put("parameters", spec.parametersJsonSchema());
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("capabilityId", capability.id);
        metadata.put("moduleId", capability.moduleId);
        metadata.put("moduleVersion", capability.moduleVersion);
        metadata.put("available", capability.available);
        metadata.put("unavailableReason", capability.unavailableReason);
        metadata.put("completion", spec.completion.name());
        List<String> effects = new ArrayList<>();
        for (CapabilitySpec.Effect effect : spec.effects) effects.add(effect.name());
        metadata.put("effects", Collections.unmodifiableList(effects));
        metadata.put("supportsCancellation", capability.supportsCancellation);
        metadata.put("requiresHostAuthorization", true);
        metadata.put("parameterCharactersLimit", 24576);
        metadata.put("inputMode", spec.resources != null ? "BOUND_RESOURCES" : spec.requiresInput ? "URI" : "NONE");
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name(capability.id));
        tool.put("title", spec.title);
        tool.put("description", spec.description);
        List<String> required = new ArrayList<>();
        if (spec.requiresInput) required.add("input");
        for (ParameterSpec parameter : spec.parameters.values()) {
            if (parameter.required) { required.add("parameters"); break; }
        }
        tool.put("inputSchema", spec.resources == null ? CapabilitySpec.objectSchema(properties, required) : ResourceTools.schema(spec));
        tool.put("x-jian", Collections.unmodifiableMap(metadata));
        return Collections.unmodifiableMap(tool);
    }

    /**
     * The host owns requestId (stable across retries); model arguments cannot choose identity,
     * components, methods or task IDs. Validate again against the current registry at dispatch.
     */
    public static Request startRequest(Capability capability, String requestId,
                                       Map<String, ?> arguments) {
        if (capability == null || capability.specification == null || capability.specification.resources != null || arguments == null
                || arguments.size() > 3) throw new IllegalArgumentException("Invalid tool arguments");
        for (String key : arguments.keySet()) {
            if (!Arrays.asList("input", "mimeType", "parameters").contains(key)) {
                throw new IllegalArgumentException("Unknown tool argument");
            }
        }
        Object rawInput = arguments.get("input"), rawMime = arguments.get("mimeType");
        if (!capability.specification.requiresInput && (arguments.containsKey("input") || arguments.containsKey("mimeType"))) {
            throw new IllegalArgumentException("This tool takes no input URI or MIME");
        }
        if ((capability.specification.requiresInput && !(rawInput instanceof String))
                || (arguments.containsKey("mimeType") && !(rawMime instanceof String))) {
            throw new IllegalArgumentException("Input and MIME must be strings");
        }
        Map<String, String> parameters = new LinkedHashMap<>();
        if (arguments.containsKey("parameters")) {
            Object raw = arguments.get("parameters");
            if (!(raw instanceof Map<?, ?>) || ((Map<?, ?>) raw).size() > 16) {
                throw new IllegalArgumentException("Parameters must be a bounded string map");
            }
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) raw).entrySet()) {
                if (!(entry.getKey() instanceof String) || !(entry.getValue() instanceof String)) {
                    throw new IllegalArgumentException("Parameter names and values must be strings");
                }
                parameters.put((String) entry.getKey(), (String) entry.getValue());
            }
        }
        Request request = Request.start(requestId, capability.id, (String) rawInput, (String) rawMime, parameters);
        if (!RequestValidator.validEnvelope(request) || !RequestValidator.validInput(request, capability)) {
            throw new IllegalArgumentException("Tool arguments do not match the capability contract");
        }
        return request;
    }
}
