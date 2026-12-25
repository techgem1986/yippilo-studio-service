package com.yippilo.studio.application.shared;

import com.yippilo.studio.application.shared.port.IdGenerator;
import java.util.UUID;

public final class UuidIdGenerator implements IdGenerator {

  @Override
  public UUID nextId() {
    return UUID.randomUUID();
  }
}
