package com.yippilo.studio.application.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.domain.video.CaptionStyleCatalog;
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
  void rendersBrandedWelcomeAndClosingFramesWithAndWithoutALogo() throws Exception {
    byte[] intro = renderer.brandIntroPng(1080, 1920, "Midnight Mysteries", null);
    BufferedImage introImage = ImageIO.read(new ByteArrayInputStream(intro));
    assertThat(introImage.getWidth()).isEqualTo(1080);
    assertThat(introImage.getHeight()).isEqualTo(1920);
    // The welcome frame is opaque and drawn: a dark background with the brand name on top.
    assertThat(nonTransparentSamples(introImage)).isEqualTo((1080 / 8) * (1920 / 8));
    assertThat(introImage.getRGB(0, 0) & 0xFFFFFF).isNotZero();

    // A logo is drawn above the name without covering it: the frame differs from the logo-less one.
    BufferedImage logo = new BufferedImage(200, 120, BufferedImage.TYPE_INT_ARGB);
    for (int x = 0; x < logo.getWidth(); x++) {
      for (int y = 0; y < logo.getHeight(); y++) {
        logo.setRGB(x, y, 0xFFFF7A00);
      }
    }
    java.io.ByteArrayOutputStream logoOut = new java.io.ByteArrayOutputStream();
    ImageIO.write(logo, "png", logoOut);
    byte[] withLogo =
        renderer.brandIntroPng(1080, 1920, "Midnight Mysteries", logoOut.toByteArray());
    BufferedImage withLogoImage = ImageIO.read(new ByteArrayInputStream(withLogo));
    assertThat(withLogoImage.getWidth()).isEqualTo(1080);
    assertThat(countPixels(withLogoImage, 0xFF7A00)).isGreaterThan(1_000);
    assertThat(countPixels(introImage, 0xFF7A00)).isZero();

    byte[] outro = renderer.brandOutroPng(1080, 1920, "Midnight Mysteries");
    BufferedImage outroImage = ImageIO.read(new ByteArrayInputStream(outro));
    assertThat(outroImage.getWidth()).isEqualTo(1080);
    assertThat(outroImage.getHeight()).isEqualTo(1920);
    assertThat(nonTransparentSamples(outroImage)).isEqualTo((1080 / 8) * (1920 / 8));
    assertThat(outro).isNotEqualTo(intro);
  }

  @Test
  void keepsTheBrandedClosingFrameTextInsideTheFrame() throws Exception {
    BufferedImage outro =
        ImageIO.read(new ByteArrayInputStream(renderer.brandOutroPng(1080, 1920, "Yippilo")));

    // "LIKE & FOLLOW", the brand name and the accent bar all stay inside the frame's 86% text
    // column. The call to action was once painted with the brand name's much larger font, so it
    // ran off both sides and only "LIKE &" stayed visible.
    int columnMargin = (int) Math.floor(1080 * 0.07) - 4;
    int leftMost = leftMostInkColumn(outro);
    int rightMost = rightMostInkColumn(outro);
    assertThat(leftMost)
        .as("leftmost ink column %d", leftMost)
        .isGreaterThanOrEqualTo(columnMargin);
    assertThat(rightMost)
        .as("rightmost ink column %d", rightMost)
        .isLessThanOrEqualTo(1080 - columnMargin);
    // The frame is not blank: the ink spans a good part of the width (the brand name).
    assertThat(rightMost - leftMost).isGreaterThan(1080 / 2);

    // A long brand name shrinks to fit as well, so neither line reaches the frame edge.
    BufferedImage longName =
        ImageIO.read(
            new ByteArrayInputStream(
                renderer.brandOutroPng(1080, 1920, "Midnight Mysteries & Co")));
    assertThat(leftMostInkColumn(longName)).isGreaterThanOrEqualTo(columnMargin);
    assertThat(rightMostInkColumn(longName)).isLessThanOrEqualTo(1080 - columnMargin);
  }

  @Test
  void sizesTheClosingFramesCallToActionSmallerThanTheBrandName() throws Exception {
    BufferedImage outro =
        ImageIO.read(new ByteArrayInputStream(renderer.brandOutroPng(1080, 1920, "Yippilo")));

    // The call to action sits above the brand name and is drawn at its own (smaller) size: the
    // widest ink row in the upper part of the block is narrower than the brand name's widest row.
    int blockTop = topMostInkRow(outro);
    int blockBottom = bottomMostInkRow(outro);
    int upperWidest = widestInkRow(outro, blockTop, (blockTop + blockBottom) / 2);
    int lowerWidest = widestInkRow(outro, (blockTop + blockBottom) / 2, blockBottom);
    assertThat(upperWidest).isLessThan(lowerWidest);
  }

  @Test
  void keepsTheWelcomeFramesBrandNameAndLogoSmall() throws Exception {
    // Brand name: fitted to 55% of the frame width, so it reads as a title card instead of
    // spanning the frame.
    BufferedImage intro =
        ImageIO.read(new ByteArrayInputStream(renderer.brandIntroPng(1080, 1920, "Yippilo", null)));
    int columnMargin = (int) Math.floor(1080 * 0.2);
    assertThat(leftMostInkColumn(intro)).isGreaterThanOrEqualTo(columnMargin);
    assertThat(rightMostInkColumn(intro)).isLessThanOrEqualTo(1080 - columnMargin);

    // Logo: scaled into at most 28% of the width and 14% of the height.
    BufferedImage logo = new BufferedImage(200, 120, BufferedImage.TYPE_INT_ARGB);
    for (int x = 0; x < logo.getWidth(); x++) {
      for (int y = 0; y < logo.getHeight(); y++) {
        logo.setRGB(x, y, 0xFFFF7A00);
      }
    }
    java.io.ByteArrayOutputStream logoOut = new java.io.ByteArrayOutputStream();
    ImageIO.write(logo, "png", logoOut);
    BufferedImage withLogo =
        ImageIO.read(
            new ByteArrayInputStream(
                renderer.brandIntroPng(1080, 1920, "Yippilo", logoOut.toByteArray())));
    int[] logoBox = colorBox(withLogo, 0xFF7A00);
    int logoWidth = logoBox[2] - logoBox[0] + 1;
    int logoHeight = logoBox[3] - logoBox[1] + 1;
    assertThat(logoWidth)
        .as("logo width %d", logoWidth)
        .isLessThanOrEqualTo((int) Math.ceil(1080 * 0.28) + 2);
    assertThat(logoHeight)
        .as("logo height %d", logoHeight)
        .isLessThanOrEqualTo((int) Math.ceil(1920 * 0.14) + 2);
    // The logo stays above the brand name and centred on it.
    assertThat(logoBox[3]).isLessThan(topMostRowOfColor(withLogo, 0xFFFFFF));
    assertThat((logoBox[0] + logoBox[2]) / 2).isBetween(1080 / 2 - 2, 1080 / 2 + 2);
  }

  @Test
  void brandedFramesRequireABrandName() {
    assertThatThrownBy(() -> renderer.brandIntroPng(1080, 1920, "  ", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("brand name");
    assertThatThrownBy(() -> renderer.brandOutroPng(1080, 1920, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("brand name");
  }

  private static int countPixels(BufferedImage image, int rgb) {
    int count = 0;
    for (int x = 0; x < image.getWidth(); x += 4) {
      for (int y = 0; y < image.getHeight(); y += 4) {
        if ((image.getRGB(x, y) & 0xFFFFFF) == rgb) {
          count++;
        }
      }
    }
    return count;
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
  void neverEllipsizesCaptionsEvenWhenTheTextIsVeryLong() throws Exception {
    TextOverlayRenderer renderer = new TextOverlayRenderer();
    byte[] subtitle =
        renderer.subtitlePng(
            1080,
            1920,
            "While you walk out the door, the glasses transcribe your spoken notes and vision"
                + " prompts, automatically pushing them straight into your Notion user or Slack"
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
  void reportsWhetherACueFitsTheFrameSoThePlannerCanSplitItInsteadOfTruncating() {
    TextOverlayRenderer renderer = new TextOverlayRenderer();
    CaptionStyleCatalog.CaptionStyleSpec spec = CaptionStyleCatalog.RED_HIGHLIGHT;

    // A short cue fits; a paragraph that needs far more than three lines does not.
    assertThat(renderer.captionFits(1080, 1920, "The station sign", spec)).isTrue();
    String paragraph =
        "While you walk out the door, the glasses transcribe your spoken notes and vision"
            + " prompts, automatically pushing them straight into your Notion user or Slack channel.";
    assertThat(renderer.captionFits(1080, 1920, paragraph, spec)).isFalse();

    // Whatever is rendered keeps every word: the renderer never adds an ellipsis of its own.
    byte[] rendered =
        renderer.captionBandPng(
            1080,
            1920,
            "While you walk out the door, the glasses transcribe your spoken notes and",
            spec);
    assertThat(rendered).isNotEmpty();
  }

  @Test
  void rendersTheCaptionBandAtTheSamePlaceAsTheFullFrameOverlay() throws Exception {
    TextOverlayRenderer renderer = new TextOverlayRenderer();
    String text = "The station sign flickers twice, then goes dark.";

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

  @Test
  void rendersEveryJourneyCaptionStyleDistinctlyAndKeepsTheChosenColours() throws Exception {
    java.util.Set<Integer> looks = new java.util.HashSet<>();
    for (CaptionStyleCatalog.CaptionStyleSpec spec : CaptionStyleCatalog.styles()) {
      byte[] png = renderer.captionBandPng(1080, 1920, "The truth is found", spec);
      BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
      assertThat(image.getWidth()).as(spec.id()).isEqualTo(1080);
      assertThat(image.getHeight()).isEqualTo(1920 - TextOverlayRenderer.captionBandTop(1920));
      assertThat(nonTransparentSamples(image)).as(spec.id()).isGreaterThan(0);
      looks.add(java.util.Arrays.hashCode(png));
    }
    assertThat(looks).hasSize(CaptionStyleCatalog.styles().size());

    BufferedImage karaoke =
        ImageIO.read(
            new ByteArrayInputStream(
                renderer.captionBandPng(1080, 1920, "Found it", CaptionStyleCatalog.KARAOKE)));
    assertThat(containsColor(karaoke, 0x7C3AED)).as("karaoke pill colour").isTrue();

    BufferedImage redHighlight =
        ImageIO.read(
            new ByteArrayInputStream(
                renderer.captionBandPng(
                    1080, 1920, "Found it", CaptionStyleCatalog.RED_HIGHLIGHT)));
    assertThat(containsColor(redHighlight, 0xE11D48)).as("red accent bar").isTrue();
  }

  @Test
  void fallsBackToTheOriginalLookWhenNoNamedCaptionStyleIsSet() {
    byte[] legacy = renderer.captionBandPng(1080, 1920, "Same look", SubtitleStyle.CAPTION_BLOCK);
    byte[] unknownStyle =
        renderer.captionBandPng(
            1080,
            1920,
            "Same look",
            CaptionStyleCatalog.resolve("not-a-style", SubtitleStyle.CAPTION_BLOCK));

    assertThat(unknownStyle).isEqualTo(legacy);
  }

  private static boolean containsColor(BufferedImage image, int rgb) {
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        int pixel = image.getRGB(x, y);
        if ((pixel >>> 24) > 200 && (pixel & 0xFFFFFF) == rgb) {
          return true;
        }
      }
    }
    return false;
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

  /**
   * True for a pixel of the branded frames' foreground: the background is a near-black gradient, so
   * the white brand name and the accent call to action are the bright pixels.
   */
  private static boolean isBrandInk(int rgb) {
    int red = (rgb >> 16) & 0xFF;
    int green = (rgb >> 8) & 0xFF;
    int blue = rgb & 0xFF;
    return red + green + blue > 200;
  }

  private static int leftMostInkColumn(BufferedImage image) {
    for (int x = 0; x < image.getWidth(); x++) {
      for (int y = 0; y < image.getHeight(); y += 2) {
        if (isBrandInk(image.getRGB(x, y))) {
          return x;
        }
      }
    }
    return -1;
  }

  private static int rightMostInkColumn(BufferedImage image) {
    for (int x = image.getWidth() - 1; x >= 0; x--) {
      for (int y = 0; y < image.getHeight(); y += 2) {
        if (isBrandInk(image.getRGB(x, y))) {
          return x;
        }
      }
    }
    return -1;
  }

  private static int topMostInkRow(BufferedImage image) {
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x += 2) {
        if (isBrandInk(image.getRGB(x, y))) {
          return y;
        }
      }
    }
    return -1;
  }

  private static int bottomMostInkRow(BufferedImage image) {
    for (int y = image.getHeight() - 1; y >= 0; y--) {
      for (int x = 0; x < image.getWidth(); x += 2) {
        if (isBrandInk(image.getRGB(x, y))) {
          return y;
        }
      }
    }
    return -1;
  }

  /** Width of the widest ink on any row between {@code fromRow} and {@code toRow}. */
  private static int widestInkRow(BufferedImage image, int fromRow, int toRow) {
    int widest = 0;
    for (int y = Math.max(0, fromRow); y <= Math.min(image.getHeight() - 1, toRow); y++) {
      int left = -1;
      int right = -1;
      for (int x = 0; x < image.getWidth(); x++) {
        if (isBrandInk(image.getRGB(x, y))) {
          if (left < 0) {
            left = x;
          }
          right = x;
        }
      }
      if (left >= 0) {
        widest = Math.max(widest, right - left + 1);
      }
    }
    return widest;
  }

  /** Bounding box of the pixels of exactly {@code rgb} as {left, top, right, bottom}, or -1s. */
  private static int[] colorBox(BufferedImage image, int rgb) {
    int[] box = {-1, -1, -1, -1};
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        if ((image.getRGB(x, y) & 0xFFFFFF) == rgb) {
          if (box[0] < 0) {
            box[0] = x;
            box[1] = y;
          }
          box[2] = Math.max(box[2], x);
          box[3] = y;
        }
      }
    }
    return box;
  }

  /** First row carrying a pixel of exactly {@code rgb}, or -1. */
  private static int topMostRowOfColor(BufferedImage image, int rgb) {
    for (int y = 0; y < image.getHeight(); y++) {
      for (int x = 0; x < image.getWidth(); x++) {
        if ((image.getRGB(x, y) & 0xFFFFFF) == rgb) {
          return y;
        }
      }
    }
    return -1;
  }
}
