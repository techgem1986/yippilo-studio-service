package com.yippilo.studio.domain.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkspaceTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  @Test
  void normalizesCurrencyAndTrimsName() {
    Workspace workspace =
        new Workspace(
            UUID.randomUUID(),
            "  Local Workspace ",
            WorkspaceType.LOCAL,
            UUID.randomUUID(),
            "UTC",
            "usd",
            NOW);

    assertThat(workspace.name()).isEqualTo("Local Workspace");
    assertThat(workspace.currency()).isEqualTo("USD");
  }

  @Test
  void rejectsInvalidCurrencyAndBlankName() {
    UUID id = UUID.randomUUID();
    assertThatThrownBy(() -> new Workspace(id, "Name", WorkspaceType.LOCAL, id, "UTC", "US", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Workspace(id, " ", WorkspaceType.LOCAL, id, "UTC", "USD", NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void updateKeepsUnspecifiedFields() {
    Workspace workspace =
        new Workspace(
            UUID.randomUUID(),
            "Original",
            WorkspaceType.TEAM,
            UUID.randomUUID(),
            "UTC",
            "USD",
            NOW);
    Workspace updated = workspace.update("Renamed", null, "EUR");

    assertThat(updated.name()).isEqualTo("Renamed");
    assertThat(updated.timezone()).isEqualTo("UTC");
    assertThat(updated.currency()).isEqualTo("EUR");
    assertThat(updated.type()).isEqualTo(WorkspaceType.TEAM);
  }
}
