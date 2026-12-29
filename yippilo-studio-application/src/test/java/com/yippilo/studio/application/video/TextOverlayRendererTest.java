package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.domain.video.SubtitleStyle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class TextOverlayRendererTest {

  private final TextOverlayRenderer renderer = new TextOverlayRenderer();

  @Test
  void rendersSubtitleAndWatermarkOverlaysAtTargetDimensions() throws Exception {
    byte[] subtitle =
        renderer.subtitlePng(
            720,
            1280,
            "A caption that wraps across several words nicely",
            SubtitleStyle.CAPTION_BLOCK);
    BufferedImage image = ImageIO.read(new ByteArrayInputStream(subtitle));
    assertThat(image.getWidth()).isEqualTo(720);
    assertThat(image.getHeight()).isEqualTo(1280);
    assertThat(nonTransparentSamples(image)).isGreaterThan(0);

    byte[] wordByWord =
        renderer.subtitlePng(1080, 1920, "Punchy words", SubtitleStyle.WORD_BY_WORD);
    BufferedImage wordImage = ImageIO.read(new ByteArrayInputStream(wordByWord));
    assertThat(wordImage.getWidth()).isEqualTo(1080);
    assertThat(nonTransparentSamples(wordImage)).isGreaterThan(0);

    byte[] watermark = renderer.watermarkPng(720, 1280, null);
    BufferedImage watermarkImage = ImageIO.read(new ByteArrayInputStream(watermark));
    assertThat(watermarkImage.getWidth()).isEqualTo(720);
    assertThat(nonTransparentSamples(watermarkImage)).isGreaterThan(0);
  }

  @Test
  void rejectsBlankSubtitleAndInvalidDimensions() {
    assertThatThrownBy(() -> renderer.subtitlePng(720, 1280, "  ", SubtitleStyle.CAPTION_BLOCK))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("subtitle");
    assertThatThrownBy(() -> renderer.subtitlePng(0, 1280, "text", SubtitleStyle.CAPTION_BLOCK))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("dimensions");
  }

  @Test
  void ellipsizesAtWordBoundariesAndKeepsCaptionsOutOfThePlatformOverlayZone() throws Exception {
    TextOverlayRenderer renderer = new TextOverlayRenderer();
    byte[] subtitle =
        renderer.subtitlePng(
            1080,
            1920,
            "While you walk out the door, the glasses transcribe your spoken notes and vision"
                + " prompts, automatically pushing them straight into your Notion workspace or Slack"
                + " channel.",
            SubtitleStyle.CAPTION_BLOCK);
    BufferedImage image = ImageIO.read(new ByteArrayInputStream(subtitle));
    int safeBottom = 1920 - (int) Math.round(1920 * TextOverlayRenderer.SAFE_BOTTOM_RATIO);
    assertThat(lowestDrawnRow(image)).isLessThanOrEqualTo(safeBottom + 2);
    int leftMost = leftMostDrawnColumn(image);
    int rightMost = rightMostDrawnColumn(image);
    assertThat(leftMost).isGreaterThanOrEqualTo(1080 / 10 - 10);
    assertThat(rightMost).isLessThanOrEqualTo(1080 - 1080 / 10 + 10);
  }

  @Test
  void fitWrapsWholeWordsAndOnlyEverEllipsizesWholeWords() {
    BufferedImage canvas = new BufferedImage(1080, 1920, BufferedImage.TYPE_INT_ARGB);
    java.awt.Graphics2D graphics = canvas.createGraphics();
    graphics.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 60));
    java.awt.FontMetrics metrics = graphics.getFontMetrics();
    String text =
        "While you walk out the door, the glasses transcribe your spoken notes and vision"
            + " prompts, automatically pushing them straight into your Notion workspace.";

    java.util.List<String> lines = TextOverlayRenderer.fit(text, metrics, 800, 3);

    assertThat(lines).hasSizeLessThanOrEqualTo(3);
    assertThat(lines.get(lines.size() - 1)).endsWith("…");
    String ellipsised = lines.get(lines.size() - 1);
    String token = ellipsised.substring(0, ellipsised.length() - 2).strip().replaceAll(".*\\s", "");
    assertThat(text).contains(token);
    assertThat(text.split("\\s+"))
        .anyMatch(
            word -> word.replaceAll("[^A-Za-z]", "").equals(token.replaceAll("[^A-Za-z]", "")));
    assertThat(lines)
        .allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(800));
  }

  @Test
  void rendersTheCaptionBandAtTheSamePlaceAsTheFullFrameOverlay() throws Exception {
    TextOverlayRenderer renderer = new TextOverlayRenderer();
    String text =
        "While you walk out the door, the glasses transcribe your spoken notes and vision"
            + " prompts, automatically pushing them straight into your Notion workspace.";

    byte[] bandBytes = renderer.captionBandPng(1080, 1920, text, SubtitleStyle.CAPTION_BLOCK);
    BufferedImage band = ImageIO.read(new ByteArrayInputStream(bandBytes));
    int bandTop = TextOverlayRenderer.captionBandTop(1920);
    assertThat(bandTop).isEqualTo(1228);
    assertThat(band.getWidth()).isEqualTo(1080);
    assertThat(band.getHeight()).isEqualTo(1920 - bandTop);
    // ~36% of the frame: the transparent top of a full-frame overlay is pure memory cost.
    assertThat(band.getHeight()).isLessThan(700);

    BufferedImage full =
        ImageIO.read(
            new ByteArrayInputStream(
                renderer.subtitlePng(1080, 1920, text, SubtitleStyle.CAPTION_BLOCK)));
    assertThat(lowestDrawnRow(band) + bandTop).isEqualTo(lowestDrawnRow(full));
  }

  private static int lowestDrawnRow(BufferedImage image) {
    for (int y = image.getHeight() - 1; y >= 0; y--) {
      for (int x = 0; x < image.getWidth(); x += 4) {
        if ((image.getRGB(x, y) >>> 24) != 0) {
          return y;
        }
      }
    }
    return -1;
  }

  private static int leftMostDrawnColumn(BufferedImage image) {
    for (int x = 0; x < image.getWidth(); x++) {
      for (int y = 0; y < image.getHeight(); y += 4) {
        if ((image.getRGB(x, y) >>> 24) != 0) {
          return x;
        }
      }
    }
    return -1;
  }

  private static int rightMostDrawnColumn(BufferedImage image) {
    for (int x = image.getWidth() - 1; x >= 0; x--) {
      for (int y = 0; y < image.getHeight(); y += 4) {
        if ((image.getRGB(x, y) >>> 24) != 0) {
          return x;
        }
      }
    }
    return -1;
  }

  private static int nonTransparentSamples(BufferedImage image) {
    int count = 0;
    for (int y = 0; y < image.getHeight(); y += 8) {
      for (int x = 0; x < image.getWidth(); x += 8) {
        if ((image.getRGB(x, y) >>> 24) != 0) {
          count++;
        }
      }
    }
    return count;
  }
}
