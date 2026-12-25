package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Default managed-billing gateway for Phase 3. The hosted gateway contract (URL, authentication,
 * funding/top-up, reconciliation) is an external prerequisite and is not represented as live here:
 * managed credentials can be configured, but every managed invocation fails explicitly instead of
 * falling back to BYOK or pretending to succeed. Phase 9 replaces this bean when the contract is
 * supplied.
 */
@Component
public class DisabledManagedBillingGateway implements ManagedBillingGateway {

  private static final Logger log = LoggerFactory.getLogger(DisabledManagedBillingGateway.class);

  public DisabledManagedBillingGateway() {
    log.info(
        "Managed billing gateway is not configured; MANAGED credentials are accepted but managed calls are blocked.");
  }

  @Override
  public boolean configured() {
    return false;
  }

  @Override
  public ManagedGatewayResult invoke(ManagedGatewayRequest request) {
    throw new ManagedGatewayException(
        ProviderFailureType.CONFIGURATION,
        false,
        "Managed billing gateway is not configured; hosted gateway contract is required.");
  }
}
