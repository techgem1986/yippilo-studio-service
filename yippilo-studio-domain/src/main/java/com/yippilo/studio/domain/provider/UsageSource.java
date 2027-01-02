package com.yippilo.studio.domain.provider;

/** Where token/cost numbers in a usage record came from. */
public enum UsageSource {
  PROVIDER_REPORTED,
  USER_REPORTED,
  /** Counted exactly by the application (images, characters). */
  MEASURED,
  ESTIMATED
}
