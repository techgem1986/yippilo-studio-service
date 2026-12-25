package com.yippilo.studio.domain.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class TaskMappingTest {

  @Test
  void unconfiguredMappingHasNoRoutingAndNeverASilentFallback() {
    TaskMapping mapping = TaskMapping.unconfigured(TaskType.TOPIC_IDEATION);
    assertThat(mapping.hasPrimary()).isFalse();
    assertThat(mapping.hasFallback()).isFalse();
    assertThat(mapping.timeoutSeconds()).isEqualTo(TaskMapping.DEFAULT_TIMEOUT_SECONDS);
    assertThat(mapping.maxRetries()).isEqualTo(TaskMapping.DEFAULT_MAX_RETRIES);
  }

  @Test
  void fallbackRequiresADistinctPrimaryModel() {
    UUID model = UUID.randomUUID();
    assertThatThrownBy(
            () -> new TaskMapping(TaskType.SCRIPT_GENERATION, null, null, UUID.randomUUID(), 60, 1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("fallbackModelId requires");
    assertThatThrownBy(() -> new TaskMapping(TaskType.SCRIPT_GENERATION, null, model, model, 60, 1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("must differ");
  }

  @Test
  void enforcesTimeoutAndRetryBounds() {
    UUID model = UUID.randomUUID();
    assertThatThrownBy(() -> new TaskMapping(TaskType.SCRIPT_GENERATION, null, model, null, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TaskMapping(TaskType.SCRIPT_GENERATION, null, model, null, 601, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TaskMapping(TaskType.SCRIPT_GENERATION, null, model, null, 60, 6))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
