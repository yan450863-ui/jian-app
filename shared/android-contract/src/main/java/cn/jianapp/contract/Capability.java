package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Capability {
    public final String id;
    public final String moduleId;
    public final long moduleVersion;
    public final int protocolMin;
    public final int protocolMax;
    public final boolean available;
    public final String unavailableReason;
    public final List<String> inputSchemes;
    public final List<String> mimeTypes;
    public final boolean supportsCancellation;
    /** Host-only metadata in v1; IntentCodec deliberately keeps the existing wire fields. */
    public final CapabilitySpec specification;

    public Capability(String id, String moduleId, long moduleVersion, int min, int max,
                      boolean available, String unavailableReason, List<String> inputSchemes,
                      List<String> mimeTypes, boolean supportsCancellation) {
        this(id, moduleId, moduleVersion, min, max, available, unavailableReason, inputSchemes,
                mimeTypes, supportsCancellation, StandardCapabilities.find(id));
    }

    public Capability(String id, String moduleId, long moduleVersion, int min, int max,
                      boolean available, String unavailableReason, List<String> inputSchemes,
                      List<String> mimeTypes, boolean supportsCancellation, CapabilitySpec specification) {
        if (id == null || moduleId == null || min < 1 || max < min || moduleVersion < 0) {
            throw new IllegalArgumentException("Invalid capability declaration");
        }
        if (specification != null && !id.equals(specification.id)) {
            throw new IllegalArgumentException("Capability specification ID mismatch");
        }
        this.id = id;
        this.moduleId = moduleId;
        this.moduleVersion = moduleVersion;
        this.protocolMin = min;
        this.protocolMax = max;
        this.available = available;
        this.unavailableReason = unavailableReason == null ? "" : unavailableReason;
        this.inputSchemes = Collections.unmodifiableList(new ArrayList<>(inputSchemes));
        this.mimeTypes = Collections.unmodifiableList(new ArrayList<>(mimeTypes));
        this.supportsCancellation = supportsCancellation;
        this.specification = specification;
    }

    /** Rebuild runtime state without losing trusted schema or completion semantics. */
    public Capability withState(boolean available, String reason, boolean cancellation) {
        return new Capability(id, moduleId, moduleVersion, protocolMin, protocolMax, available,
                reason, inputSchemes, mimeTypes, cancellation, specification);
    }
}
