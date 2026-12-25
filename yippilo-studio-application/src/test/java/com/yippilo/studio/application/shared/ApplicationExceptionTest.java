package com.yippilo.studio.application.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApplicationExceptionTest {

  @Test
  void carriesCodeCategoryAndMessage() {
    ApplicationException error = ApplicationException.notFound("TOPIC_NOT_FOUND", "Topic missing");

    assertThat(error.code()).isEqualTo("TOPIC_NOT_FOUND");
    assertThat(error.category()).isEqualTo(ErrorCategory.NOT_FOUND);
    assertThat(error.getMessage()).isEqualTo("Topic missing");
  }
}
