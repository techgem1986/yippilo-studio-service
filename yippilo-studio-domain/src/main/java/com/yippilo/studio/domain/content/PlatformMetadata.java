package com.yippilo.studio.domain.content;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Platform-specific publishing metadata generated for a script (FR-CONT-012). */
public record PlatformMetadata(
    UUID scriptId,
    Map<String, Object> youtube,
    Map<String, Object> facebook,
    Map<String, Object> instagram) {

  public PlatformMetadata {
    Objects.requireNonNull(scriptId, "scriptId");
    youtube = copy(youtube);
    facebook = copy(facebook);
    instagram = copy(instagram);
  }

  /** Serialises the three platform sections for the script's JSONB column. */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("youtube", youtube);
    map.put("facebook", facebook);
    map.put("instagram", instagram);
    return map;
  }

  private static Map<String, Object> copy(Map<String, Object> source) {
    return source == null
        ? Map.of()
        : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(source));
  }
}
