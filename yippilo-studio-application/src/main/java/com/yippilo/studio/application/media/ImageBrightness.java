package com.yippilo.studio.application.media;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Measures and lifts the brightness of generated stills (FR-MEDIA-002).
 *
 * <p>Image models frequently return murky frames that look fine on a desktop monitor and become an
 * unreadable grey blur on a phone. The mean luma (0–255) of every generated image is measured; an
 * image below {@link #MIN_MEAN_LUMA} is lifted with a brightening pass before it is stored, and the
 * measured value is recorded in the asset metadata so the render quality report can warn about
 * images that stayed dark.
 */
public final class ImageBrightness {

  /** Mean luma (0–255) below which a generated image is considered too dark for a phone screen. */
  public static final double MIN_MEAN_LUMA = 60.0;

  /** A measured image: the (possibly lifted) bytes plus the mean luma before and after. */
  public record Result(byte[] bytes, double meanLuma, boolean lifted) {}

  private ImageBrightness() {}

  /** Mean luma (0–255) of an encoded image, or {@code null} when it cannot be decoded. */
  public static Double meanLuma(byte[] imageBytes) {
    BufferedImage image = decode(imageBytes);
    return image == null ? null : meanLuma(image);
  }

  private static double meanLuma(BufferedImage image) {
    long sum = 0;
    long count = 0;
    int step = Math.max(1, Math.min(image.getWidth(), image.getHeight()) / 200);
    for (int y = 0; y < image.getHeight(); y += step) {
      for (int x = 0; x < image.getWidth(); x += step) {
        int rgb = image.getRGB(x, y);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        sum += Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
        count++;
      }
    }
    return count == 0 ? 0 : (double) sum / count;
  }

  /**
   * Returns the image lifted to {@link #MIN_MEAN_LUMA} when it is too dark, or the original bytes
   * unchanged when it is already bright enough (or cannot be decoded).
   */
  public static Result ensureMinimumLuma(byte[] imageBytes) {
    BufferedImage image = decode(imageBytes);
    if (image == null) {
      return new Result(imageBytes, Double.NaN, false);
    }
    double luma = meanLuma(image);
    if (luma >= MIN_MEAN_LUMA) {
      return new Result(imageBytes, luma, false);
    }
    double gain = Math.min(2.4, MIN_MEAN_LUMA / Math.max(1.0, luma));
    BufferedImage lifted =
        new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = lifted.createGraphics();
    try {
      for (int y = 0; y < image.getHeight(); y++) {
        for (int x = 0; x < image.getWidth(); x++) {
          int rgb = image.getRGB(x, y);
          int r = clamp((int) Math.round(((rgb >> 16) & 0xFF) * gain));
          int g = clamp((int) Math.round(((rgb >> 8) & 0xFF) * gain));
          int b = clamp((int) Math.round((rgb & 0xFF) * gain));
          lifted.setRGB(x, y, (r << 16) | (g << 8) | b);
        }
      }
    } finally {
      graphics.dispose();
    }
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      ImageIO.write(lifted, "png", out);
      return new Result(out.toByteArray(), meanLuma(lifted), true);
    } catch (IOException exception) {
      return new Result(imageBytes, luma, false);
    }
  }

  private static int clamp(int value) {
    return Math.max(0, Math.min(255, value));
  }

  private static BufferedImage decode(byte[] imageBytes) {
    if (imageBytes == null || imageBytes.length == 0) {
      return null;
    }
    try {
      return ImageIO.read(new ByteArrayInputStream(imageBytes));
    } catch (IOException | RuntimeException exception) {
      return null;
    }
  }
}
