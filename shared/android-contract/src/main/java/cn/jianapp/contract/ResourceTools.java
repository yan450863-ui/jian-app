// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

import java.util.*;

/** Bound resource IDs only. Resolution must check authenticated owner, current consent and URI grants. */
public final class ResourceTools {
    public static final String SOURCE = "source", TARGET = "target";
    public interface Resolver { String resolve(String reference, String role); }
    private ResourceTools() {}
    public static boolean validReference(String value) {
        return value != null && value.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    }
    static Map<String, Object> schema(CapabilitySpec specification) {
        Map<String, Object> reference = new LinkedHashMap<>();
        reference.put("type", "string"); reference.put("format", "uuid");
        reference.put("pattern", "^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$");
        reference.put("description", "resources.bind返回且属于当前调用方/能力授权的资源编号，不是URI或路径。");
        Map<String, Object> list = new LinkedHashMap<>(); list.put("type", "array"); list.put("minItems", 1);
        list.put("maxItems", specification.resources.maxSources); list.put("uniqueItems", true); list.put("items", reference);
        Map<String, Object> properties = new LinkedHashMap<>(); properties.put("sources", list);
        List<String> required = new ArrayList<>(Arrays.asList("sources"));
        if (specification.resources.requiresTargetTree) { properties.put("target", reference); required.add("target"); }
        properties.put("parameters", specification.parametersJsonSchema());
        for (ParameterSpec p : specification.parameters.values()) if (p.required) { required.add("parameters"); break; }
        return CapabilitySpec.objectSchema(properties, required);
    }
    public static Request startRequest(Capability capability, String requestId, Map<String, ?> arguments, Resolver resolver) {
        CapabilitySpec spec = capability == null ? null : capability.specification;
        if (spec == null || spec.resources == null || !spec.resources.automationReferences || arguments == null || resolver == null)
            throw new IllegalArgumentException("Resource tool unavailable");
        Set<String> keys = new HashSet<>(Arrays.asList("sources", "parameters"));
        if (spec.resources.requiresTargetTree) keys.add("target");
        if (!keys.containsAll(arguments.keySet()) || !(arguments.get("sources") instanceof List<?>)) throw new IllegalArgumentException("Invalid resource arguments");
        List<?> ids = (List<?>) arguments.get("sources");
        if (ids.isEmpty() || ids.size() > spec.resources.maxSources || new HashSet<>(ids).size() != ids.size()) throw new IllegalArgumentException("Invalid source references");
        List<String> sources = new ArrayList<>();
        for (Object id : ids) { if (!(id instanceof String) || !validReference((String) id)) throw new IllegalArgumentException("Invalid source reference"); sources.add(resolver.resolve((String) id, SOURCE)); }
        String target = null;
        if (spec.resources.requiresTargetTree) {
            Object id = arguments.get("target");
            if (!(id instanceof String) || !validReference((String) id)) throw new IllegalArgumentException("Invalid target reference");
            target = resolver.resolve((String) id, TARGET);
        }
        Map<String, String> parameters = new LinkedHashMap<>();
        if (arguments.containsKey("parameters")) {
            if (!(arguments.get("parameters") instanceof Map<?, ?>)) throw new IllegalArgumentException("Invalid parameters");
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) arguments.get("parameters")).entrySet()) {
                if (!(entry.getKey() instanceof String) || !(entry.getValue() instanceof String)) throw new IllegalArgumentException("Parameters must be strings");
                parameters.put((String) entry.getKey(), (String) entry.getValue());
            }
        }
        Request request = Request.startResources(requestId, capability.id, new ResourceSet(sources, null, target), parameters);
        if (!RequestValidator.validEnvelope(request) || !RequestValidator.validInput(request, capability)) throw new IllegalArgumentException("Invalid resource request");
        return request;
    }
}
