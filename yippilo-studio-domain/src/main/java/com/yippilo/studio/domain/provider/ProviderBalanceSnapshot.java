package com.yippilo.studio.domain.provider;

import java.math.BigDecimal;
import java.util.UUID;

/** Provider balance snapshot captured when the provider exposes a balance endpoint (FR-AI-011). */
public record ProviderBalanceSnapshot(
    UUID id,
    UUID workspaceId,
    UUID providerId,
    UUID credentialId,
    BigDecimal balance,
    String unit,
    String currency,
    String detail) {}
