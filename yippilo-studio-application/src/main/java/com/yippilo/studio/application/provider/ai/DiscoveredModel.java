package com.yippilo.studio.application.provider.ai;

import com.yippilo.studio.domain.provider.CapabilitiesSource;
import com.yippilo.studio.domain.provider.Capability;
import java.util.List;
import java.util.Map;

/** A model discovered from a provider API or a static catalog snapshot (FR-AI-005/006). */
public record DiscoveredModel(
    String externalModelId,
    String displayName,
    Capability modelType,
    List<Capability> capabilities,
    CapabilitiesSource capabilitiesSource,
    Map<String, Object> pricing,
    Integer latencyMs) {}
