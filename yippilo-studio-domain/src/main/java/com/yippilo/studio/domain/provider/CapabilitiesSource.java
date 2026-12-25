package com.yippilo.studio.domain.provider;

/** Where a model's capability metadata came from; never presented as something it is not. */
public enum CapabilitiesSource {
  CONFIGURED,
  STATIC_CATALOG,
  DISCOVERED
}
