package com.yippilo.studio.application.provider;

import com.yippilo.studio.domain.provider.ProviderCredential;
import java.math.BigDecimal;

/**
 * Credential with its monthly budget, committed spend (month-to-date) and the transient detail of
 * the most recent validation attempt (never contains secrets) for API responses.
 */
public record CredentialView(
    ProviderCredential credential,
    BigDecimal monthlyBudgetUsd,
    BigDecimal spentUsd,
    String validationDetail) {

  public CredentialView(
      ProviderCredential credential, BigDecimal monthlyBudgetUsd, BigDecimal spentUsd) {
    this(credential, monthlyBudgetUsd, spentUsd, null);
  }
}
