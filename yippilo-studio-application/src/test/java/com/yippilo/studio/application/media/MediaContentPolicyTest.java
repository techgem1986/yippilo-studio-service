package com.yippilo.studio.application.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.media.MediaKind;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class MediaContentPolicyTest {

  private static final byte[] PNG =
      Base64.getDecoder()
          .decode(
              "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

  private final MediaContentPolicy policy = new MediaContentPolicy(1024 * 1024);

  private static String errorCode(Throwable throwable) {
    return ((ApplicationException) throwable).code();
  }

  @Test
  void detectsImagesVideoAndAudioFromMagicBytes() {
    var png = policy.detect(PNG, "image/png");
    assertThat(png.mimeType()).isEqualTo("image/png");
    assertThat(png.kind()).isEqualTo(MediaKind.IMAGE);
    assertThat(png.extension()).isEqualTo("png");

    var jpeg = policy.detect(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00}, null);
    assertThat(jpeg.mimeType()).isEqualTo("image/jpeg");
    assertThat(jpeg.kind()).isEqualTo(MediaKind.IMAGE);

    var webp =
        policy.detect(
            concat(
                "RIFF".getBytes(StandardCharsets.ISO_8859_1),
                new byte[4],
                "WEBP".getBytes(StandardCharsets.ISO_8859_1)),
            "application/octet-stream");
    assertThat(webp.mimeType()).isEqualTo("image/webp");

    var mp4 = policy.detect(mp4Header("isom"), "video/mp4");
    assertThat(mp4.mimeType()).isEqualTo("video/mp4");
    assertThat(mp4.kind()).isEqualTo(MediaKind.VIDEO_CLIP);
    assertThat(mp4.extension()).isEqualTo("mp4");

    var mov = policy.detect(mp4Header("qt  "), null);
    assertThat(mov.mimeType()).isEqualTo("video/quicktime");

    var m4a = policy.detect(mp4Header("M4A "), null);
    assertThat(m4a.kind()).isEqualTo(MediaKind.AUDIO);
    assertThat(m4a.mimeType()).isEqualTo("audio/mp4");

    var webm = policy.detect(new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0, 0}, "video/webm");
    assertThat(webm.mimeType()).isEqualTo("video/webm");

    var wav =
        policy.detect(
            concat(
                "RIFF".getBytes(StandardCharsets.ISO_8859_1),
                new byte[4],
                "WAVE".getBytes(StandardCharsets.ISO_8859_1)),
            null);
    assertThat(wav.mimeType()).isEqualTo("audio/wav");

    var mp3 = policy.detect("ID3\u0003\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1), null);
    assertThat(mp3.mimeType()).isEqualTo("audio/mpeg");

    var flac = policy.detect("fLaC\u0000\u0000\u0000".getBytes(StandardCharsets.ISO_8859_1), null);
    assertThat(flac.mimeType()).isEqualTo("audio/flac");

    var vtt =
        policy.detect(
            "WEBVTT\n\n00:00.000 --> 00:01.000".getBytes(StandardCharsets.UTF_8), "text/vtt");
    assertThat(vtt.kind()).isEqualTo(MediaKind.SUBTITLE);
    assertThat(vtt.mimeType()).isEqualTo("text/vtt");

    var srt =
        policy.detect(
            "1\n00:00:00,000 --> 00:00:02,000\nHello world".getBytes(StandardCharsets.UTF_8),
            "text/plain");
    assertThat(srt.kind()).isEqualTo(MediaKind.SUBTITLE);
    assertThat(srt.mimeType()).isEqualTo("application/x-subrip");
  }

  @Test
  void rejectsMismatchedDeclaredTypesUnsupportedContentAndEmptyUploads() {
    assertThatThrownBy(() -> policy.detect(PNG, "application/pdf"))
        .isInstanceOf(ApplicationException.class)
        .satisfies(error -> assertThat(errorCode(error)).isEqualTo("MEDIA_CONTENT_TYPE_MISMATCH"));

    byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
    assertThatThrownBy(() -> policy.detect(html, "text/html"))
        .isInstanceOf(ApplicationException.class)
        .satisfies(error -> assertThat(errorCode(error)).isEqualTo("UNSUPPORTED_MEDIA_TYPE"));

    assertThatThrownBy(
            () -> policy.detect("plain text only".getBytes(StandardCharsets.UTF_8), "text/plain"))
        .isInstanceOf(ApplicationException.class)
        .satisfies(error -> assertThat(errorCode(error)).isEqualTo("UNSUPPORTED_MEDIA_TYPE"));

    assertThatThrownBy(() -> policy.validateSize(0))
        .isInstanceOf(ApplicationException.class)
        .satisfies(error -> assertThat(errorCode(error)).isEqualTo("EMPTY_UPLOAD"));

    assertThatThrownBy(() -> policy.validateSize(policy.maxUploadBytes() + 1))
        .isInstanceOf(ApplicationException.class)
        .satisfies(error -> assertThat(errorCode(error)).isEqualTo("UPLOAD_TOO_LARGE"));
  }

  @Test
  void resolvesRequestedKindsAndSanitisesFileNames() {
    var detected = policy.detect("ID3\u0003\u0000".getBytes(StandardCharsets.ISO_8859_1), null);
    assertThat(policy.resolveKind(null, detected)).isEqualTo(MediaKind.AUDIO);
    assertThat(policy.resolveKind(MediaKind.MUSIC, detected)).isEqualTo(MediaKind.MUSIC);
    assertThatThrownBy(() -> policy.resolveKind(MediaKind.IMAGE, detected))
        .isInstanceOf(ApplicationException.class)
        .satisfies(error -> assertThat(errorCode(error)).isEqualTo("MEDIA_KIND_MISMATCH"));

    assertThat(MediaContentPolicy.sanitizeFileName("../../etc/passwd")).isEqualTo("passwd");
    assertThat(MediaContentPolicy.sanitizeFileName("my poster (final).png"))
        .isEqualTo("my_poster__final_.png");
    assertThat(MediaContentPolicy.sanitizeFileName(null)).isEqualTo("upload");
    assertThat(MediaContentPolicy.labelFromFileName("my_poster.png")).isEqualTo("my poster");
  }

  private static byte[] mp4Header(String brand) {
    return concat(
        new byte[] {0, 0, 0, 0x18},
        "ftyp".getBytes(StandardCharsets.ISO_8859_1),
        brand.getBytes(StandardCharsets.ISO_8859_1),
        new byte[8]);
  }

  private static byte[] concat(byte[]... parts) {
    int length = 0;
    for (byte[] part : parts) {
      length += part.length;
    }
    byte[] result = new byte[length];
    int offset = 0;
    for (byte[] part : parts) {
      System.arraycopy(part, 0, result, offset, part.length);
      offset += part.length;
    }
    return result;
  }
}
