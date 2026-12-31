package com.yippilo.studio.adapters.content;

import com.yippilo.studio.application.content.port.ArtStylePreviewLibrary;
import com.yippilo.studio.domain.content.JourneyCatalog;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Serves the bundled art-style preview thumbnails from the classpath ({@code
 * studio-art-styles/<styleId>.jpg}). Each image is a small illustrative scene rendered in that
 * style; the style name and prompt hint used for generation live in {@link JourneyCatalog}.
 */
@Component
public class ClasspathArtStylePreviewLibrary implements ArtStylePreviewLibrary {

  private static final String RESOURCE_PREFIX = "studio-art-styles/";
  private static final String MIME_TYPE = "image/jpeg";
  private static final String EXTENSION = "jpg";

  private final Map<String, Preview> cache = new ConcurrentHashMap<>();

  @Override
  public Optional<Preview> find(String styleId) {
    return JourneyCatalog.artStyle(styleId)
        .flatMap(style ->
            Optional.ofNullable(cache.computeIfAbsent(style.id(), id -> load(style).orElse(null))));
  }

  private Optional<Preview> load(JourneyCatalog.ArtStyle style) {
    ClassPathResource resource =
        new ClassPathResource(RESOURCE_PREFIX + style.id() + "." + EXTENSION);
    if (!resource.exists()) {
      return Optional.empty();
    }
    try (InputStream stream = resource.getInputStream()) {
      return Optional.of(new Preview(style.id(), stream.readAllBytes(), MIME_TYPE, EXTENSION));
    } catch (IOException exception) {
      throw new UncheckedIOException(
          "Could not read the art-style preview for " + style.id(), exception);
    }
  }
}
