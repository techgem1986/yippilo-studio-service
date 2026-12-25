package com.yippilo.studio.application.provider;

import com.yippilo.studio.domain.provider.ProviderCredential;
import java.math.BigDecimal;

/** Credential with its monthly budget and committed spend (month-to-date) for API responses. */
public record CredentialView(
    ProviderCredential credential, BigDecimal monthlyBudgetUsd, BigDecimal spentUsd) {}
