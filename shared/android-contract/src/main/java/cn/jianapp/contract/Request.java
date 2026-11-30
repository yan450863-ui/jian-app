package cn.jianapp.contract;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Request {
    public final int protocolMin;
    public final int protocolMax;
    public final String requestId;
    public final String method;
    public final String capabilityId;
    public final String taskId;
    public final String input;
    public final String mimeType;
    public final Map<String, String> parameters;
    /** Host-internal typed resources; the frozen v1 Intent wire cannot transport this field. */
    public final ResourceSet resources;

    public Request(int min, int max, String requestId, String method, String capabilityId,
                   String taskId, String input, String mimeType, Map<String, String> parameters) {
        this(min, max, requestId, method, capabilityId, taskId, input, mimeType, parameters, null);
    }

    private Request(int min, int max, String requestId, String method, String capabilityId,
                    String taskId, String input, String mimeType, Map<String, String> parameters, ResourceSet resources) {
        this.protocolMin = min;
        this.protocolMax = max;
        this.requestId = requestId;
        this.method = method;
        this.capabilityId = capabilityId;
        this.taskId = taskId;
        this.input = input;
        this.mimeType = mimeType;
        this.parameters = immutable(parameters);
        this.resources = resources;
    }

    public static Request list(String requestId) {
        return new Request(1, 1, requestId, Protocol.LIST, null, null, null, null, null);
    }

    public static Request get(String requestId, String capabilityId) {
        return new Request(1, 1, requestId, Protocol.GET, capabilityId, null, null, null, null);
    }

    public static Request start(String requestId, String capabilityId, String input,
                                String mimeType, Map<String, String> parameters) {
        return new Request(1, 1, requestId, Protocol.START, capabilityId, null, input, mimeType, parameters);
    }

    public static Request task(String requestId, String method, String capabilityId, String taskId) {
        return new Request(1, 1, requestId, method, capabilityId, taskId, null, null, null);
    }

    /** Trusted host adapter only until a transport supports and verifies every resource grant. */
    public static Request startResources(String requestId, String capabilityId, ResourceSet resources,
                                         Map<String, String> parameters) {
        return new Request(1, 1, requestId, Protocol.START, capabilityId, null, null, null, parameters,
                java.util.Objects.requireNonNull(resources));
    }

    static Map<String, String> immutable(Map<String, String> source) {
        return Collections.unmodifiableMap(source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source));
    }
}
