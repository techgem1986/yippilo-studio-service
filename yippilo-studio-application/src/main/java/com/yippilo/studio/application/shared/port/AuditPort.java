package com.yippilo.studio.application.shared.port;

/** Append-only audit trail boundary. */
public interface AuditPort {

  void record(AuditEntry entry);
}
