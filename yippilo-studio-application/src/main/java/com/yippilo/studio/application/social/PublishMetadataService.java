package com.yippilo.studio.application.social;

import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.domain.content.PlatformMetadata;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Builds the caption, title and hashtags used when publishing a video. The script's platform
 * metadata (model-generated, FR-CONT-012) is preferred; when it cannot be produced the copy falls
 * back to the video title plus hashtags derived from it, so a publish never carries empty text.
 */
public final class PublishMetadataService {

  /** Final copy for one platform target. */
  public record PublishCopy(String title, String caption) {}

  private final ScriptService scriptService;

  public PublishMetadataService(ScriptService scriptService) {
    this.scriptService = scriptService;
  }

  public PublishCopy copyFor(
      UUID actorUserId, UUID userId, UUID scriptId, String fallbackTitle, SocialPlatform platform) {
    String title = fallbackTitle == null ? "" : fallbackTitle.trim();
    Map<String, Object> section = section(metadata(actorUserId, userId, scriptId), platform);
    String generatedTitle = text(section.get("title"));
    if (!generatedTitle.isBlank()) {
      title = generatedTitle;
    }
    String description = text(section.get("description"));
    if (description.isBlank()) {
      description = text(section.get("caption"));
    }
    String hashtags = hashtags(section);
    if (hashtags.isBlank()) {
      hashtags = fallbackHashtags(title);
    }
    StringBuilder caption = new StringBuilder();
    if (!description.isBlank()) {
      caption.append(description);
    } else if (!title.isBlank()) {
      caption.append(title);
    }
    if (!hashtags.isBlank()) {
      if (caption.length() > 0) {
        caption.append("\n\n");
      }
      caption.append(hashtags);
    }
    return new PublishCopy(title, caption.toString());
  }

  private PlatformMetadata metadata(UUID actorUserId, UUID userId, UUID scriptId) {
    if (scriptId == null) {
      return null;
    }
    try {
      return scriptService.metadata(actorUserId, userId, scriptId, null);
    } catch (RuntimeException exception) {
      // No routed text model or an unparseable response: fall back to the deterministic copy.
      return null;
    }
  }

  private static Map<String, Object> section(PlatformMetadata metadata, SocialPlatform platform) {
    if (metadata == null) {
      return Map.of();
    }
    return switch (platform) {
      case YOUTUBE -> metadata.youtube();
      case FACEBOOK -> metadata.facebook();
      case INSTAGRAM -> metadata.instagram();
    };
  }

  private static String text(Object value) {
    return value == null ? "" : value.toString().trim();
  }

  private static String hashtags(Map<String, Object> section) {
    List<String> tokens = new ArrayList<>();
    for (String key : List.of("hashtags", "tags")) {
      Object value = section.get(key);
      if (value instanceof Collection<?> collection) {
        for (Object item : collection) {
          addTag(tokens, item);
        }
      } else if (value != null) {
        for (String part : value.toString().split("[,\\s]+")) {
          addTag(tokens, part);
        }
      }
    }
    return String.join(" ", tokens.stream().distinct().toList());
  }

  private static void addTag(List<String> tokens, Object raw) {
    String tag = normalizeHashtag(raw);
    if (!tag.isBlank()) {
      tokens.add(tag);
    }
  }

  private static String normalizeHashtag(Object raw) {
    if (raw == null) {
      return "";
    }
    String cleaned = raw.toString().trim().replaceAll("[^A-Za-z0-9_#]", "");
    if (cleaned.isEmpty() || cleaned.equals("#")) {
      return "";
    }
    return cleaned.startsWith("#") ? cleaned : "#" + cleaned;
  }

  private static String fallbackHashtags(String title) {
    if (title == null || title.isBlank()) {
      return "";
    }
    List<String> words = new ArrayList<>();
    for (String word : title.split("[^A-Za-z0-9]+")) {
      if (word.length() >= 4 && words.size() < 3 && !words.contains(word)) {
        words.add(word);
      }
    }
    StringBuilder builder = new StringBuilder();
    for (String word : words) {
      if (builder.length() > 0) {
        builder.append(' ');
      }
      builder.append('#').append(word);
    }
    return builder.toString();
  }
}
