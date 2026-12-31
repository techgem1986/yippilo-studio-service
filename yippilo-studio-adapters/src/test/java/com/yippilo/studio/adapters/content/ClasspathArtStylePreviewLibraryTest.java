package com.yippilo.studio.adapters.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.content.port.ArtStylePreviewLibrary;
import com.yippilo.studio.domain.content.JourneyCatalog;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClasspathArtStylePreviewLibraryTest {

  private final ClasspathArtStylePreviewLibrary library = new ClasspathArtStylePreviewLibrary();

  @Test
  void servesAPreviewThumbnailForEveryArtStylePreset() {
    Set<Integer> fingerprints = new HashSet<>();
    for (JourneyCatalog.ArtStyle style : JourneyCatalog.artStyles()) {
      ArtStylePreviewLibrary.Preview preview = library.find(style.id()).orElseThrow();
      assertThat(preview.mimeType()).isEqualTo("image/jpeg");
      assertThat(preview.extension()).isEqualTo("jpg");
      assertThat(preview.image().length).as(style.id()).isGreaterThan(2_000);
      // JPEG files start with the FF D8 marker.
      assertThat((preview.image()[0] & 0xFF)).isEqualTo(0xFF);
      assertThat((preview.image()[1] & 0xFF)).isEqualTo(0xD8);
      fingerprints.add(Arrays.hashCode(preview.image()));
    }
    assertThat(fingerprints).hasSize(JourneyCatalog.artStyles().size());
  }

  @Test
  void rejectsUnknownStyleIds() {
    assertThat(library.find("not-a-style")).isEmpty();
    assertThat(library.find(null)).isEmpty();
  }
}
