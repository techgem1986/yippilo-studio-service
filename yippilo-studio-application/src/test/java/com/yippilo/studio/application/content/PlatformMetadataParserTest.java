package com.yippilo.studio.application.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.domain.content.PlatformMetadata;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlatformMetadataParserTest {

  private static final UUID SCRIPT_ID = new UUID(2, 2);

  @Test
  void parsesSectionedMetadataIntoPlatformMaps() {
    String text =
        """
        ```text
        [YOUTUBE]
        title: The hidden cost of cheap gear
        description: First line of the description.
        second line continues the description
        tags: tech, ai, review
        [FACEBOOK]
        title: Cheap gear trap
        description: Facebook copy
        [INSTAGRAM]
        caption: Cheap gear? Watch this first.
        hashtags: #tech #ai
        ```
        """;

    PlatformMetadata metadata = PlatformMetadataParser.parse(SCRIPT_ID, text);

    assertThat(metadata.scriptId()).isEqualTo(SCRIPT_ID);
    assertThat(metadata.youtube()).containsEntry("title", "The hidden cost of cheap gear");
    assertThat(metadata.youtube().get("description").toString())
        .contains("First line of the description.")
        .contains("second line continues");
    assertThat(metadata.youtube()).containsEntry("tags", List.of("tech", "ai", "review"));
    assertThat(metadata.facebook()).containsEntry("description", "Facebook copy");
    assertThat(metadata.instagram()).containsEntry("hashtags", List.of("#tech", "#ai"));
  }

  @Test
  void missingSectionsAreReturnedAsEmptyMapsAndMissingFormatIsRejected() {
    PlatformMetadata onlyYoutube =
        PlatformMetadataParser.parse(SCRIPT_ID, "[YOUTUBE]\ntitle: Only YouTube\n");
    assertThat(onlyYoutube.youtube()).containsEntry("title", "Only YouTube");
    assertThat(onlyYoutube.facebook()).isEmpty();
    assertThat(onlyYoutube.instagram()).isEmpty();

    assertThatThrownBy(() -> PlatformMetadataParser.parse(SCRIPT_ID, "not metadata at all"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
