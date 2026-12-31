package com.yippilo.studio.adapters.content;

import com.yippilo.studio.application.content.port.StudioMusicLibrary;
import com.yippilo.studio.domain.content.JourneyCatalog;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Serves the bundled studio music loops from the classpath ({@code studio-music/<trackId>.mp3}).
 * The files are short royalty-free loops; the renderer repeats them with FFmpeg ({@code
 * -stream_loop -1 -t <video length>}), so one loop covers any video duration.
 */
@Component
public class ClasspathStudioMusicLibrary implements StudioMusicLibrary {

  private static final String RESOURCE_PREFIX = "studio-music/";
  private static final String MIME_TYPE = "audio/mpeg";
  private static final String EXTENSION = "mp3";
  private static final int LOOP_SECONDS = 16;

  private final Map<String, Track> cache = new ConcurrentHashMap<>();

  @Override
  public Optional<Track> find(String trackId) {
    return JourneyCatalog.musicPreset(trackId)
        .flatMap(preset ->
            Optional.ofNullable(
                cache.computeIfAbsent(preset.id(), id -> load(preset).orElse(null))));
  }

  @Override
  public List<Track> all() {
    return JourneyCatalog.musicPresets().stream()
        .map(preset -> find(preset.id()))
        .flatMap(Optional::stream)
        .toList();
  }

  private Optional<Track> load(JourneyCatalog.MusicPreset preset) {
    ClassPathResource resource =
        new ClassPathResource(RESOURCE_PREFIX + preset.id() + "." + EXTENSION);
    if (!resource.exists()) {
      return Optional.empty();
    }
    try (InputStream stream = resource.getInputStream()) {
      byte[] audio = stream.readAllBytes();
      return Optional.of(
          new Track(
              preset.id(),
              preset.name(),
              preset.description(),
              audio,
              MIME_TYPE,
              EXTENSION,
              LOOP_SECONDS));
    } catch (IOException exception) {
      throw new UncheckedIOException(
          "Could not read the studio music loop " + preset.id(), exception);
    }
  }
}
