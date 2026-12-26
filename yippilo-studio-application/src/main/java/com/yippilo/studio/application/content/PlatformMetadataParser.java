package com.yippilo.studio.application.content;

import com.yippilo.studio.domain.content.PlatformMetadata;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the sectioned platform metadata response requested by the metadata prompt: {@code
 * [YOUTUBE]}, {@code [FACEBOOK]}, {@code [INSTAGRAM]} sections of {@code key: value} lines
 * (FR-CONT-012). Tag/hashtag fields become token lists; descriptions support continuation lines.
 */
public final class PlatformMetadataParser {

  private static final Pattern HEADER =
      Pattern.compile("^\\[(YOUTUBE|FACEBOOK|INSTAGRAM)]$", Pattern.CASE_INSENSITIVE);
  private static final Pattern TOKEN_SPLIT = Pattern.compile("[,\\s]+");

  private PlatformMetadataParser() {}

  public static PlatformMetadata parse(UUID scriptId, String text) {
    Map<String, Map<String, Object>> sections = new LinkedHashMap<>();
    String current = null;
    String lastKey = null;
    if (text != null) {
      for (String rawLine : text.split("\\R")) {
        String line = rawLine.strip();
        if (line.isEmpty() || line.startsWith("```")) {
          continue;
        }
        Matcher header = HEADER.matcher(line);
        if (header.matches()) {
          current = header.group(1).toUpperCase(Locale.ROOT);
          sections.computeIfAbsent(current, key -> new LinkedHashMap<>());
          lastKey = null;
          continue;
        }
        if (current == null) {
          continue;
        }
        Map<String, Object> fields = sections.get(current);
        int colon = line.indexOf(':');
        if (colon <= 0) {
          if (lastKey != null) {
            Object previous = fields.get(lastKey);
            fields.put(lastKey, (previous == null ? "" : previous + "\n") + line);
          }
          continue;
        }
        String key = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
        String value = line.substring(colon + 1).strip();
        if ("tags".equals(key)) {
          fields.put(key, splitCommaList(value));
          lastKey = null;
        } else if ("hashtags".equals(key)) {
          fields.put(key, splitTokens(value));
          lastKey = null;
        } else {
          fields.put(key, value);
          lastKey = key;
        }
      }
    }
    if (sections.isEmpty()) {
      throw new IllegalArgumentException("no platform metadata sections found in the response");
    }
    return new PlatformMetadata(
        scriptId,
        sections.getOrDefault("YOUTUBE", Map.of()),
        sections.getOrDefault("FACEBOOK", Map.of()),
        sections.getOrDefault("INSTAGRAM", Map.of()));
  }

  private static List<String> splitTokens(String value) {
    List<String> tokens = new ArrayList<>();
    if (value == null || value.isBlank()) {
      return tokens;
    }
    for (String part : TOKEN_SPLIT.split(value.strip())) {
      String token = part.strip();
      if (!token.isEmpty() && !tokens.contains(token)) {
        tokens.add(token);
      }
    }
    return tokens;
  }

  /** Tags may be multi-word phrases, so only commas separate tag entries. */
  private static List<String> splitCommaList(String value) {
    List<String> tokens = new ArrayList<>();
    if (value == null || value.isBlank()) {
      return tokens;
    }
    for (String part : value.split(",")) {
      String token = part.strip();
      if (!token.isEmpty() && !tokens.contains(token)) {
        tokens.add(token);
      }
    }
    return tokens;
  }
}
