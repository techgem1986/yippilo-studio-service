package com.yippilo.studio.api.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.domain.content.JourneyCatalog;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;

class ContentDtosTest {

  @Test
  void everyJourneyArtStyleHintFitsTheSeriesVisualStyleLimit() throws Exception {
    Size limit =
        ContentDtos.CreateSeriesRequest.class
            .getDeclaredField("visualStyle")
            .getAnnotation(Size.class);
    assertThat(limit).as("@Size on CreateSeriesRequest.visualStyle").isNotNull();
    // The journey copies the chosen art style's prompt hint into visualStyle: a hint longer than
    // the DTO limit makes "Save series" fail with VALIDATION_FAILED for exactly that style.
    assertThat(JourneyCatalog.artStyles())
        .allSatisfy(style ->
            assertThat(style.promptHint())
                .as("art style %s prompt hint", style.id())
                .hasSizeLessThanOrEqualTo(limit.max()));
  }
}
