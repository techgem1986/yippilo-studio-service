package com.yippilo.studio.application.content.port;

import java.util.List;
import java.util.Optional;

/**
 * The studio's bundled background-music library: one real audio loop per journey music preset
 * ({@code JourneyCatalog.musicPresets()}). It backs the journey preview and, when a series has
 * background-music presets, the music bed of the rendered video — no provider call needed.
 */
public interface StudioMusicLibrary {

  /** One bundled track: metadata plus the audio bytes served as the preview/download. */
  record Track(
      String id,
      String name,
      String description,
      byte[] audio,
      String mimeType,
      String extension,
      int durationSeconds) {}

  Optional<Track> find(String trackId);

  List<Track> all();
}
