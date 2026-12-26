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
