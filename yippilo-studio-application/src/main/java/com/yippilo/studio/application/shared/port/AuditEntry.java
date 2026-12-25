package com.yippilo.studio.application.shared.port;

import java.util.Map;
import java.util.UUID;

/** One audit record; detail must never contain credentials, tokens or full secrets. */
public record AuditEntry(
    UUID workspaceId,
    UUID actorUserId,
    String action,
    String entityType,
    String entityId,
    Map<String, Object> detail) {

  public AuditEntry {
    detail = detail == null ? Map.of() : Map.copyOf(detail);
  }
}
