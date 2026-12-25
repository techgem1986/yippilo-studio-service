package com.yippilo.studio.application.shared.port;

import java.util.UUID;

/** Supplies identifiers so use cases can be tested deterministically. */
@FunctionalInterface
public interface IdGenerator {

  UUID nextId();
}
