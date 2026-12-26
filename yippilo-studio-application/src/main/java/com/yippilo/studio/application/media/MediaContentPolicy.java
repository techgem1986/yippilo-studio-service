package com.yippilo.studio.application.media;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.media.MediaKind;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Upload content policy (FR-MEDIA-004, SRS §10.3): size limits, magic-byte content sniffing,
 * declared-vs-detected MIME comparison, kind compatibility and file-name sanitisation. Declared
 * content types are never trusted on their own; SVG/HTML/executable payloads are rejected.
 */
public final class MediaContentPolicy {

  /** Detected content classification derived from magic bytes, never from the client. */
  public record DetectedContent(String mimeType, MediaKind kind, String extension) {}

  private static final int SNIFF_BYTES = 64;
  private static final Map<String, String> MIME_ALIASES =
      Map.of(
          "image/jpg", "image/jpeg",
          "audio/mp3", "audio/mpeg",
          "audio/x-wav", "audio/wav",
          "audio/x-mpeg", "audio/mpeg",
          "audio/m4a", "audio/mp4",
          "audio/x-m4a", "audio/mp4",
          "text/srt", "application/x-subrip",
          "video/mov", "video/quicktime",
          "video/m4v", "video/mp4");

  private final long maxUploadBytes;

  public MediaContentPolicy(long maxUploadBytes) {
    if (maxUploadBytes < 1) {
      throw new IllegalArgumentException("maxUploadBytes must be >= 1");
    }
    this.maxUploadBytes = maxUploadBytes;
  }

  public static int sniffBytes() {
    return SNIFF_BYTES;
  }

  public long maxUploadBytes() {
    return maxUploadBytes;
  }

  public void validateSize(long sizeBytes) {
    if (sizeBytes <= 0) {
      throw ApplicationException.validation("EMPTY_UPLOAD", "The uploaded file is empty.");
    }
    if (sizeBytes > maxUploadBytes) {
      throw ApplicationException.payloadTooLarge(
          "UPLOAD_TOO_LARGE",
          "The uploaded file exceeds the configured limit of " + maxUploadBytes + " bytes.");
    }
  }

  /** Detects content from the file header and checks the declared content type against it. */
  public DetectedContent detect(byte[] header, String declaredContentType) {
    DetectedContent detected = sniff(header);
    String declared = canonicalMime(declaredContentType);
    boolean genericPlainTextSubtitle =
        "text/plain".equals(declared) && detected.kind() == MediaKind.SUBTITLE;
    if (declared != null
        && !"application/octet-stream".equals(declared)
        && !declared.endsWith("/*")
        && !declared.equals(detected.mimeType())
        && !genericPlainTextSubtitle) {
      throw ApplicationException.validation(
          "MEDIA_CONTENT_TYPE_MISMATCH",
          "Declared content type "
              + declared
              + " does not match the detected content ("
              + detected.mimeType()
              + ").");
    }
    return detected;
  }

  /** Resolves the requested upload kind against the detected content class. */
  public MediaKind resolveKind(MediaKind requested, DetectedContent detected) {
    if (requested == null) {
      return detected.kind();
    }
    if (requested == detected.kind()) {
      return requested;
    }
    if (requested == MediaKind.MUSIC && detected.kind() == MediaKind.AUDIO) {
      return MediaKind.MUSIC;
    }
    throw ApplicationException.validation(
        "MEDIA_KIND_MISMATCH",
        "Requested kind "
            + requested
            + " is not compatible with the uploaded "
            + detected.kind()
            + " content.");
  }

  /** Strips directories and unsafe characters; never used as an object key. */
  public static String sanitizeFileName(String original) {
    String name = original == null ? "" : original.trim();
    int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
    if (slash >= 0) {
      name = name.substring(slash + 1);
    }
    name = name.replaceAll("[^A-Za-z0-9._-]", "_");
    name = name.replaceAll("\\.{2,}", ".");
    while (name.startsWith(".")) {
      name = name.substring(1);
    }
    if (name.length() > 120) {
      int dot = name.lastIndexOf('.');
      String extension = dot > 0 && dot < name.length() - 1 ? name.substring(dot) : "";
      if (extension.length() > 10) {
        extension = "";
      }
      name = name.substring(0, Math.max(1, 120 - extension.length())) + extension;
    }
    return name.isBlank() ? "upload" : name;
  }

  /** Human label default derived from a sanitised file name (extension stripped). */
  public static String labelFromFileName(String sanitizedFileName) {
    String name = sanitizedFileName == null ? "" : sanitizedFileName;
    int dot = name.lastIndexOf('.');
    String base = dot > 0 ? name.substring(0, dot) : name;
    base = base.replace('_', ' ').trim();
    if (base.isEmpty()) {
      base = "Uploaded media";
    }
    return base.length() > 160 ? base.substring(0, 160).trim() : base;
  }

  private static DetectedContent sniff(byte[] header) {
    int length = header == null ? 0 : header.length;
    if (length >= 8
        && (header[0] & 0xFF) == 0x89
        && header[1] == 'P'
        && header[2] == 'N'
        && header[3] == 'G'
        && header[4] == 0x0D
        && header[5] == 0x0A
        && header[6] == 0x1A
        && header[7] == 0x0A) {
      return new DetectedContent("image/png", MediaKind.IMAGE, "png");
    }
    if (length >= 3
        && (header[0] & 0xFF) == 0xFF
        && (header[1] & 0xFF) == 0xD8
        && (header[2] & 0xFF) == 0xFF) {
      return new DetectedContent("image/jpeg", MediaKind.IMAGE, "jpg");
    }
    if (length >= 6 && (startsWith(header, "GIF87a") || startsWith(header, "GIF89a"))) {
      return new DetectedContent("image/gif", MediaKind.IMAGE, "gif");
    }
    if (length >= 12 && startsWith(header, "RIFF")) {
      String form = ascii(header, 8, 4);
      if ("WEBP".equals(form)) {
        return new DetectedContent("image/webp", MediaKind.IMAGE, "webp");
      }
      if ("WAVE".equals(form)) {
        return new DetectedContent("audio/wav", MediaKind.AUDIO, "wav");
      }
      if ("AVI ".equals(form)) {
        return new DetectedContent("video/x-msvideo", MediaKind.VIDEO_CLIP, "avi");
      }
    }
    if (length >= 12 && ascii(header, 4, 4).equals("ftyp")) {
      String brand = ascii(header, 8, 4);
      if (brand.startsWith("M4A")) {
        return new DetectedContent("audio/mp4", MediaKind.AUDIO, "m4a");
      }
      if ("qt  ".equals(brand)) {
        return new DetectedContent("video/quicktime", MediaKind.VIDEO_CLIP, "mov");
      }
      return new DetectedContent("video/mp4", MediaKind.VIDEO_CLIP, "mp4");
    }
    if (length >= 4
        && (header[0] & 0xFF) == 0x1A
        && (header[1] & 0xFF) == 0x45
        && (header[2] & 0xFF) == 0xDF
        && (header[3] & 0xFF) == 0xA3) {
      return new DetectedContent("video/webm", MediaKind.VIDEO_CLIP, "webm");
    }
    if (length >= 3 && startsWith(header, "ID3")) {
      return new DetectedContent("audio/mpeg", MediaKind.AUDIO, "mp3");
    }
    if (length >= 2
        && (header[0] & 0xFF) == 0xFF
        && (header[1] & 0xE0) == 0xE0
        && (header[1] & 0x06) != 0) {
      return new DetectedContent("audio/mpeg", MediaKind.AUDIO, "mp3");
    }
    if (length >= 4 && startsWith(header, "OggS")) {
      return new DetectedContent("audio/ogg", MediaKind.AUDIO, "ogg");
    }
    if (length >= 4 && startsWith(header, "fLaC")) {
      return new DetectedContent("audio/flac", MediaKind.AUDIO, "flac");
    }
    if (length >= 6 && startsWith(header, "WEBVTT")) {
      return new DetectedContent("text/vtt", MediaKind.SUBTITLE, "vtt");
    }
    if (looksLikeSrt(header, length)) {
      return new DetectedContent("application/x-subrip", MediaKind.SUBTITLE, "srt");
    }
    throw ApplicationException.validation(
        "UNSUPPORTED_MEDIA_TYPE",
        "Unsupported upload content. Allowed media: PNG/JPEG/GIF/WebP images, MP4/MOV/WebM/AVI"
            + " video, MP3/WAV/OGG/FLAC/M4A audio and SRT/VTT subtitles.");
  }

  private static boolean looksLikeSrt(byte[] header, int length) {
    if (length < 8) {
      return false;
    }
    for (int index = 0; index < length; index++) {
      int value = header[index] & 0xFF;
      if (value == 0) {
        return false;
      }
      if (value < 0x09 || (value > 0x0D && value < 0x20)) {
        return false;
      }
    }
    String text = new String(header, 0, length, StandardCharsets.UTF_8);
    return text.contains("-->");
  }

  private static String canonicalMime(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    int semicolon = normalized.indexOf(';');
    if (semicolon >= 0) {
      normalized = normalized.substring(0, semicolon).trim();
    }
    return MIME_ALIASES.getOrDefault(normalized, normalized);
  }

  private static boolean startsWith(byte[] header, String prefix) {
    return ascii(header, 0, prefix.length()).equals(prefix);
  }

  private static String ascii(byte[] header, int offset, int length) {
    if (header == null || offset < 0 || length < 0 || offset + length > header.length) {
      return "";
    }
    return new String(header, offset, length, StandardCharsets.ISO_8859_1);
  }
}
