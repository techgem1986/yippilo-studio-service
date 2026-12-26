package com.yippilo.studio.domain.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.domain.provider.CostType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MediaAssetTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  private MediaAsset sample() {
    return new MediaAsset(
        UUID.randomUUID(),
        UUID.randomUUID(),
        MediaKind.IMAGE,
        "Hero shot",
        "A cinematic skyline",
        null,
        null,
        AssetSource.AI,
        "AI-generated image; provider terms apply",
        null,
        "Generated image; source: AI",
        "image/png",
        1024,
        512,
        512,
        null,
        new BigDecimal("0.04"),
        CostType.ESTIMATED,
        1,
        null,
        null,
        null,
        UUID.randomUUID(),
        NOW,
        NOW);
  }

  private MediaAsset asset(
      MediaKind kind, String label, BigDecimal durationSeconds, BigDecimal costUsd) {
    return new MediaAsset(
        UUID.randomUUID(),
        UUID.randomUUID(),
        kind,
        label,
        "",
        null,
        null,
        AssetSource.AI,
        null,
        null,
        "Generated",
        kind == MediaKind.VIDEO_CLIP ? "video/mp4" : "image/png",
        10,
        null,
        null,
        durationSeconds,
        costUsd,
        CostType.ESTIMATED,
        1,
        null,
        null,
        null,
        null,
        NOW,
        NOW);
  }

  @Test
  void rejectsBlankLabelsOversizedDurationsAndNegativeCosts() {
    assertThatThrownBy(() -> asset(MediaKind.IMAGE, "  ", null, BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("label");
    assertThatThrownBy(
            () -> asset(MediaKind.VIDEO_CLIP, "Clip", BigDecimal.valueOf(99999), BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("durationSeconds");
    assertThatThrownBy(() -> asset(MediaKind.IMAGE, "Hero", null, new BigDecimal("-1")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("costUsd");
  }

  @Test
  void versionSnapshotAdvancesCurrentVersionAndReplacesMetadata() {
    MediaAsset asset = sample();
    Instant later = NOW.plusSeconds(60);

    MediaAsset updated =
        asset.withVersionSnapshot(
            2,
            "image/webp",
            2048,
            800,
            600,
            null,
            "Regenerated image",
            "AI-generated image; provider terms apply",
            "Provider attribution",
            new BigDecimal("0.08"),
            CostType.ACTUAL,
            later);

    assertThat(updated.currentVersion()).isEqualTo(2);
    assertThat(updated.contentType()).isEqualTo("image/webp");
    assertThat(updated.sizeBytes()).isEqualTo(2048);
    assertThat(updated.provenance()).isEqualTo("Regenerated image");
    assertThat(updated.costUsd()).isEqualByComparingTo("0.08");
    assertThat(updated.costType()).isEqualTo(CostType.ACTUAL);
    assertThat(updated.updatedAt()).isEqualTo(later);
    assertThat(updated.createdAt()).isEqualTo(asset.createdAt());
  }

  @Test
  void versionRejectsTraversalKeysAndInvalidChecksums() {
    UUID assetId = UUID.randomUUID();
    assertThatThrownBy(() ->
            new MediaAssetVersion(
                UUID.randomUUID(),
                assetId,
                1,
                "../escape.png",
                "image/png",
                10,
                "a".repeat(64),
                "provenance",
                null,
                null,
                Map.of(),
                null,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("objectKey");
    assertThatThrownBy(() ->
            new MediaAssetVersion(
                UUID.randomUUID(),
                assetId,
                1,
                "workspaces/ws/media/asset/v1/file.png",
                "image/png",
                10,
                "not-a-checksum",
                "provenance",
                null,
                null,
                Map.of(),
                null,
                NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("checksumSha256");
  }

  @Test
  void mediaKindsParseCaseInsensitivelyAndIdentifyTracks() {
    assertThat(MediaKind.parse("image")).contains(MediaKind.IMAGE);
    assertThat(MediaKind.parse(" video_clip ")).contains(MediaKind.VIDEO_CLIP);
    assertThat(MediaKind.parse("nope")).isEmpty();
    assertThat(MediaKind.parse(null)).isEmpty();
    assertThat(MediaKind.AUDIO.isTrack()).isTrue();
    assertThat(MediaKind.SUBTITLE.isTrack()).isTrue();
    assertThat(MediaKind.IMAGE.isTrack()).isFalse();
    assertThat(AssetSource.parse("upload")).contains(AssetSource.UPLOAD);
  }
}
