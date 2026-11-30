// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Trusted host declaration; never accepts schemas or executable validators from a request. */
public final class CapabilitySpec {
    public enum Completion { INTERACTIVE_HANDOFF, BACKGROUND_RESULT }
    public enum Effect { READ_INPUT, NETWORK, CREATE_OUTPUT, OPEN_UI }

    public final String id;
    public final String title;
    public final String description;
    public final Completion completion;
    public final List<Effect> effects;
    public final Map<String, ParameterSpec> parameters;
    /** Non-null declarations are host-internal until multi-resource authorization has a wire. */
    public final ResourceSpec resources;
    public final boolean requiresInput;

    public CapabilitySpec(String id, String title, String description, Completion completion,
                          List<Effect> effects, ParameterSpec... parameters) {
        this(id, title, description, completion, effects, null, parameters);
    }

    public CapabilitySpec(String id, String title, String description, Completion completion,
                          List<Effect> effects, ResourceSpec resources, ParameterSpec... parameters) {
        this(id, title, description, completion, effects, resources, true, parameters);
    }

    public static CapabilitySpec noInput(String id, String title, String description, Completion completion,
                                         List<Effect> effects, ParameterSpec... parameters) {
        return new CapabilitySpec(id, title, description, completion, effects, null, false, parameters);
    }

    private CapabilitySpec(String id, String title, String description, Completion completion,
                           List<Effect> effects, ResourceSpec resources, boolean requiresInput, ParameterSpec... parameters) {
        if (!RequestValidator.validId(id) || title == null || title.isEmpty() || title.length() > 80
                || description == null || description.isEmpty() || description.length() > 1024
                || RequestValidator.hasControl(title) || RequestValidator.hasControl(description)
                || parameters == null || parameters.length > 16) {
            throw new IllegalArgumentException("Invalid capability specification");
        }
        this.id = id;
        this.title = title;
        this.description = description;
        this.completion = Objects.requireNonNull(completion);
        this.resources = resources;
        this.requiresInput = requiresInput;
        List<Effect> effectCopy = new ArrayList<>(Objects.requireNonNull(effects));
        if (effectCopy.isEmpty() || effectCopy.contains(null)
                || new java.util.HashSet<>(effectCopy).size() != effectCopy.size()) {
            throw new IllegalArgumentException("Explicit unique effects required");
        }
        this.effects = Collections.unmodifiableList(effectCopy);
        Map<String, ParameterSpec> declarations = new LinkedHashMap<>();
        for (ParameterSpec parameter : parameters) {
            Objects.requireNonNull(parameter);
            if (declarations.put(parameter.name, parameter) != null) {
                throw new IllegalArgumentException("Duplicate parameter declaration");
            }
        }
        this.parameters = Collections.unmodifiableMap(declarations);
    }

    public boolean acceptsParameters(Map<String, String> values) {
        if (!RequestValidator.validStringMap(values, 16, 24576)) return false;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            ParameterSpec rule = parameters.get(entry.getKey());
            if (rule == null || !rule.accepts(entry.getValue())) return false;
        }
        for (ParameterSpec rule : parameters.values()) {
            if (rule.required && !values.containsKey(rule.name)) return false;
        }
        return true;
    }

    public Map<String, Object> parametersJsonSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (ParameterSpec parameter : parameters.values()) {
            properties.put(parameter.name, parameter.jsonSchema());
            if (parameter.required) required.add(parameter.name);
        }
        return objectSchema(properties, required);
    }

    static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Collections.unmodifiableMap(new LinkedHashMap<>(properties)));
        schema.put("required", Collections.unmodifiableList(new ArrayList<>(required)));
        schema.put("additionalProperties", false);
        return Collections.unmodifiableMap(schema);
    }
}
