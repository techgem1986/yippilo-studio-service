package com.yippilo.studio.adapters.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.content.port.StudioMusicLibrary;
import com.yippilo.studio.domain.content.JourneyCatalog;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClasspathStudioMusicLibraryTest {

  private final ClasspathStudioMusicLibrary library = new ClasspathStudioMusicLibrary();

  @Test
  void servesEveryJourneyMusicPresetAsABundledLoop() {
    assertThat(library.all()).hasSize(JourneyCatalog.musicPresets().size());

    StudioMusicLibrary.Track track = library.find("creepy-melody").orElseThrow();
    assertThat(track.name()).isEqualTo("Creepy melody");
    assertThat(track.description()).isEqualTo("Haunting and unsettling melody");
    assertThat(track.mimeType()).isEqualTo("audio/mpeg");
    assertThat(track.extension()).isEqualTo("mp3");
    assertThat(track.durationSeconds()).isEqualTo(16);
    assertThat(track.audio().length).isGreaterThan(10_000);
    byte[] audio = track.audio();
    assertThat(audio[0] == 'I' || (audio[0] & 0xFF) == 0xFF).isTrue();
  }

  @Test
  void everyPresetHasItsOwnDistinctTrackAndUnknownIdsAreRejected() {
    Set<Integer> fingerprints = new HashSet<>();
    for (JourneyCatalog.MusicPreset preset : JourneyCatalog.musicPresets()) {
      StudioMusicLibrary.Track track = library.find(preset.id()).orElseThrow();
      fingerprints.add(Arrays.hashCode(track.audio()));
    }
    assertThat(fingerprints).hasSize(JourneyCatalog.musicPresets().size());
    assertThat(library.find("not-a-track")).isEmpty();
    assertThat(library.find(null)).isEmpty();
  }
}
