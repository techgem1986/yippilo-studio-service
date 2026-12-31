package com.yippilo.studio.application.content.port;

import java.util.Optional;

/**
 * Bundled preview thumbnails for the journey's art-style presets ({@code
 * JourneyCatalog.artStyles()}): one image per style rendered in that style, shown on the art-style
 * step cards.
 */
public interface ArtStylePreviewLibrary {

  record Preview(String styleId, byte[] image, String mimeType, String extension) {}

  Optional<Preview> find(String styleId);
}
