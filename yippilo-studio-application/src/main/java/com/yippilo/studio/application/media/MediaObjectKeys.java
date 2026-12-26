package com.yippilo.studio.application.media;

import com.yippilo.studio.domain.media.MediaKind;
import java.util.UUID;

/** Server-side object key layout; client-supplied file names never become object keys. */
public final class MediaObjectKeys {

  private MediaObjectKeys() {}

  public static String forVersion(UUID workspaceId, UUID assetId, int version, String extension) {
    String normalizedExtension = normalizeExtension(extension);
    return "workspaces/"
        + workspaceId
        + "/media/"
        + assetId
        + "/v"
        + version
        + "/"
        + UUID.randomUUID()
        + "."
        + normalizedExtension;
  }

  public static String normalizeExtension(String extension) {
    if (extension == null) {
      return "bin";
    }
    String cleaned =
        extension.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
    if (cleaned.isEmpty() || cleaned.length() > 8) {
      return "bin";
    }
    return cleaned;
  }

  /** Response content type → stored extension for generated assets. */
  public static String extensionForContentType(String contentType) {
    if (contentType == null) {
      return "bin";
    }
    String normalized = contentType.trim().toLowerCase(java.util.Locale.ROOT);
    int semicolon = normalized.indexOf(';');
    if (semicolon >= 0) {
      normalized = normalized.substring(0, semicolon).trim();
    }
    return switch (normalized) {
      case "image/png" -> "png";
      case "image/jpeg", "image/jpg" -> "jpg";
      case "image/gif" -> "gif";
      case "image/webp" -> "webp";
      case "video/mp4" -> "mp4";
      case "video/quicktime" -> "mov";
      case "video/webm" -> "webm";
      case "video/x-msvideo" -> "avi";
      case "audio/mpeg", "audio/mp3" -> "mp3";
      case "audio/wav", "audio/x-wav" -> "wav";
      case "audio/ogg" -> "ogg";
      case "audio/flac" -> "flac";
      case "audio/mp4", "audio/m4a" -> "m4a";
      case "text/vtt" -> "vtt";
      case "application/x-subrip", "text/srt", "text/plain" -> "srt";
      default -> "bin";
    };
  }

  /** Preferred extension for a media kind when the provider did not label the content type. */
  public static String defaultExtension(MediaKind kind) {
    return switch (kind) {
      case IMAGE -> "png";
      case VIDEO_CLIP -> "mp4";
      case AUDIO -> "mp3";
      case MUSIC -> "mp3";
      case SUBTITLE -> "srt";
    };
  }
}
