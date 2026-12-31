package com.yippilo.studio.api.social;

import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.social.MediaRelayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Public, token-gated relay for rendered videos (HOSTED_RELAY media delivery, SRS §3.2).
 *
 * <p>Instagram ({@code video_url}) and Facebook ({@code file_url}) download the video themselves,
 * so they need a publicly reachable URL. This endpoint serves the object under the studio's own
 * origin using an expiring, tamper-evident token minted by {@link MediaRelayService} — no session,
 * no storage credentials, no bucket exposure. {@code Range} requests are honoured because the
 * platforms probe with partial reads.
 */
@RestController
@RequestMapping("/api/v1/public/media")
@Tag(name = "Social")
public class PublicMediaRelayController {

  private final MediaRelayService relayService;
  private final ObjectStoragePort storage;

  public PublicMediaRelayController(MediaRelayService relayService, ObjectStoragePort storage) {
    this.relayService = relayService;
    this.storage = storage;
  }

  @GetMapping("/{token}")
  @Operation(summary = "Serve a rendered video to a publishing platform via a signed relay token")
  public ResponseEntity<StreamingResponseBody> relay(
      @PathVariable String token,
      @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) {
    String objectKey =
        relayService
            .objectKey(token)
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "MEDIA_RELAY_TOKEN_INVALID", "This media link is invalid or has expired."));
    if (!storage.exists(objectKey)) {
      throw ApplicationException.notFound(
          "MEDIA_RELAY_OBJECT_MISSING", "The linked video is no longer available.");
    }
    long size = storage.size(objectKey);
    if (size <= 0) {
      throw ApplicationException.notFound(
          "MEDIA_RELAY_OBJECT_MISSING", "The linked video is empty.");
    }
    ByteRange requested = ByteRange.parse(range, size);
    if (requested == null) {
      return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
          .header(HttpHeaders.CONTENT_RANGE, "bytes */" + size)
          .build();
    }
    StreamingResponseBody body = output -> stream(objectKey, requested, output);
    ResponseEntity.BodyBuilder response =
        ResponseEntity.status(requested.partial() ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK)
            .contentType(MediaType.parseMediaType("video/mp4"))
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .cacheControl(CacheControl.noStore())
            .contentLength(requested.length());
    if (requested.partial()) {
      response.header(HttpHeaders.CONTENT_RANGE, requested.contentRange(size));
    }
    return response.body(body);
  }

  private void stream(String objectKey, ByteRange range, OutputStream output) throws IOException {
    try (InputStream content = storage.openStream(objectKey)) {
      skipFully(content, range.start());
      byte[] buffer = new byte[64 * 1024];
      long remaining = range.length();
      while (remaining > 0) {
        int read = content.read(buffer, 0, (int) Math.min(buffer.length, remaining));
        if (read < 0) {
          break;
        }
        output.write(buffer, 0, read);
        remaining -= read;
      }
      output.flush();
    }
  }

  private static void skipFully(InputStream content, long bytes) throws IOException {
    long remaining = bytes;
    while (remaining > 0) {
      long skipped = content.skip(remaining);
      if (skipped <= 0) {
        if (content.read() < 0) {
          return;
        }
        remaining--;
        continue;
      }
      remaining -= skipped;
    }
  }

  /** Inclusive byte range requested by the platform (a full read when no Range header is sent). */
  record ByteRange(long start, long end, boolean partial) {

    static ByteRange parse(String header, long size) {
      if (header == null || header.isBlank()) {
        return new ByteRange(0, size - 1, false);
      }
      String value = header.trim();
      if (!value.startsWith("bytes=")) {
        return null;
      }
      String spec = value.substring("bytes=".length()).split(",")[0].trim();
      int dash = spec.indexOf('-');
      if (dash < 0) {
        return null;
      }
      String from = spec.substring(0, dash).trim();
      String to = spec.substring(dash + 1).trim();
      try {
        long start;
        long end;
        if (from.isEmpty()) {
          // Suffix range: the last N bytes.
          long suffix = Long.parseLong(to);
          if (suffix <= 0) {
            return null;
          }
          start = Math.max(0, size - suffix);
          end = size - 1;
        } else {
          start = Long.parseLong(from);
          end = to.isEmpty() ? size - 1 : Math.min(Long.parseLong(to), size - 1);
        }
        if (start < 0 || start >= size || end < start) {
          return null;
        }
        return new ByteRange(start, end, true);
      } catch (NumberFormatException exception) {
        return null;
      }
    }

    long length() {
      return end - start + 1;
    }

    String contentRange(long size) {
      return "bytes " + start + "-" + end + "/" + size;
    }
  }
}
