package com.yippilo.studio.application.identity;

import java.time.Duration;

/** Authorization and throttle policy for identity flows, supplied from configuration. */
public record IdentityPolicy(
    boolean allowRegistration,
    int maxFailedLogins,
    Duration lockDuration,
    Duration verificationTokenTtl,
    Duration passwordResetTokenTtl) {

  public IdentityPolicy {
    if (maxFailedLogins < 1) {
      throw new IllegalArgumentException("maxFailedLogins must be >= 1");
    }
    if (lockDuration == null || lockDuration.isNegative() || lockDuration.isZero()) {
      throw new IllegalArgumentException("lockDuration must be positive");
    }
    if (verificationTokenTtl == null
        || verificationTokenTtl.isNegative()
        || verificationTokenTtl.isZero()) {
      throw new IllegalArgumentException("verificationTokenTtl must be positive");
    }
    if (passwordResetTokenTtl == null
        || passwordResetTokenTtl.isNegative()
        || passwordResetTokenTtl.isZero()) {
      throw new IllegalArgumentException("passwordResetTokenTtl must be positive");
    }
  }
}
