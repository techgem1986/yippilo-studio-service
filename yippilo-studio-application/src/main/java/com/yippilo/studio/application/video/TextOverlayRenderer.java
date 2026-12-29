package com.yippilo.studio.application.video;

import com.yippilo.studio.domain.video.SubtitleStyle;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * Renders subtitle and watermark text into transparent PNG overlays with Java2D (FR-VID-007).
 * Overlay images are composited by the FFmpeg renderer with the {@code overlay} filter, so the
 * filter graph never carries user-supplied text: no drawtext/libass build dependency and no filter
 * string injection surface. Rendering is deterministic for a given size/text/style.
 */
public final class TextOverlayRenderer {

  /** Caption block height limit; cues are pre-split so a caption normally fits in two lines. */
  static final int MAX_CAPTION_LINES = 3;

  /**
   * Captions stay above the bottom {@value #SAFE_BOTTOM_RATIO} of the frame: short-form platforms
   * overlay the username, description and audio ticker across that zone, so anything lower is
   * covered in the published video.
   */
  static final double SAFE_BOTTOM_RATIO = 0.16;

  private static final int FONT_STEP = 8;
  private static final int MIN_FONT_STEP = 64;

  /**
   * Share of the frame covered by the caption band. Caption overlays are rendered at this height
   * only, because a full-frame RGBA overlay costs FFmpeg ~8 MB per video frame and the top two
   * thirds are fully transparent; the band keeps the pixels it needs and is overlaid at {@link
   * #captionBandTop(int)}.
   */
  static final double CAPTION_BAND_RATIO = 0.36;

  /** First pixel row of the caption band for a frame of the given height. */
  public static int captionBandTop(int frameHeight) {
    return Math.max(0, frameHeight - (int) Math.ceil(frameHeight * CAPTION_BAND_RATIO));
  }

  /** Renders a caption block (or word-by-word styled line) near the bottom of a full-frame PNG. */
  public byte[] subtitlePng(int width, int height, String text, SubtitleStyle style) {
    return renderCaption(width, height, 0, text, style);
  }

  /**
   * Renders the caption into a band-sized PNG ({@code width × (height - captionBandTop(height))})
   * that the renderer overlays at {@link #captionBandTop(int)} — identical pixels to the full-frame
   * overlay at a fraction of the memory and decode cost.
   */
  public byte[] captionBandPng(int width, int frameHeight, String text, SubtitleStyle style) {
    return renderCaption(width, frameHeight, captionBandTop(frameHeight), text, style);
  }

  private byte[] renderCaption(
      int width, int height, int offsetY, String text, SubtitleStyle style) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("subtitle text is required");
    }
    BufferedImage image = canvas(width, Math.max(1, height - offsetY));
    Graphics2D graphics = graphics(image);
    try {
      boolean wordByWord = style == SubtitleStyle.WORD_BY_WORD;
      String rendered = wordByWord ? text.trim().toUpperCase(Locale.ROOT) : text.trim();
      int baseFontSize = wordByWord ? Math.max(24, height / 16) : Math.max(20, height / 22);
      int padding = Math.max(12, height / 72);
      int horizontalMargin = Math.max(padding + 4, width / 10);
      int maxTextWidth = Math.max(120, width - horizontalMargin * 2);
      FontMetrics metrics = null;
      List<String> lines = new ArrayList<>();
      // Shrink the font before dropping words, so captions stay complete and readable on a phone.
      for (int step = 100; step >= MIN_FONT_STEP; step -= FONT_STEP) {
        int fontSize = Math.max(16, baseFontSize * step / 100);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, fontSize));
        metrics = graphics.getFontMetrics();
        lines = wrap(rendered, metrics, maxTextWidth);
        if (lines.size() <= MAX_CAPTION_LINES) {
          break;
        }
      }
      if (lines.size() > MAX_CAPTION_LINES) {
        lines = fit(rendered, metrics, maxTextWidth, MAX_CAPTION_LINES);
      }
      int lineHeight = metrics.getHeight();
      int bottomMargin = Math.max(padding * 2, (int) Math.round(height * SAFE_BOTTOM_RATIO));
      int blockHeight = lines.size() * lineHeight;
      int textWidth = 0;
      for (String line : lines) {
        textWidth = Math.max(textWidth, metrics.stringWidth(line));
      }
      int boxWidth = Math.min(textWidth + padding * 2, width - horizontalMargin * 2);
      int boxX = Math.max(horizontalMargin, (width - boxWidth) / 2);
      int boxY =
          Math.max(
              0, Math.max(padding, height - bottomMargin - blockHeight - padding * 2) - offsetY);
      graphics.setColor(new Color(0, 0, 0, 150));
      graphics.fillRoundRect(
          boxX, boxY, boxWidth, blockHeight + padding * 2, padding * 2, padding * 2);
      int y = boxY + padding + metrics.getAscent();
      for (String line : lines) {
        int lineX = Math.max(horizontalMargin, (width - metrics.stringWidth(line)) / 2);
        graphics.setColor(new Color(0, 0, 0, 210));
        graphics.drawString(line, lineX + 2, y + 2);
        graphics.setColor(Color.WHITE);
        graphics.drawString(line, lineX, y);
        y += lineHeight;
      }
      return png(image);
    } finally {
      graphics.dispose();
    }
  }

  /**
   * Wraps text into at most {@code maxLines} lines, putting the remainder behind an ellipsis on a
   * word boundary. Words are never split and the last line is only shortened when the text
   * genuinely cannot fit, so a caption never ends mid-word.
   */
  static List<String> fit(String text, FontMetrics metrics, int maxWidth, int maxLines) {
    List<String> lines = new ArrayList<>();
    for (String paragraph : text.split("\\R")) {
      String trimmed = paragraph.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      StringBuilder line = new StringBuilder();
      for (String word : trimmed.split("\\s+")) {
        String candidate = line.length() == 0 ? word : line + " " + word;
        if (metrics.stringWidth(candidate) <= maxWidth) {
          line.setLength(0);
          line.append(candidate);
          continue;
        }
        if (line.length() > 0) {
          if (lines.size() + 1 == maxLines) {
            lines.add(ellipsize(line.toString(), metrics, maxWidth));
            return lines.size() > 0 ? lines : List.of("…");
          }
          lines.add(line.toString());
          line.setLength(0);
        }
        if (lines.size() + 1 == maxLines) {
          lines.add(ellipsize(word, metrics, maxWidth));
          return lines;
        }
        line.append(word);
      }
      if (line.length() > 0) {
        lines.add(line.toString());
      }
    }
    return lines;
  }

  private static String ellipsize(String text, FontMetrics metrics, int maxWidth) {
    String trimmed = text.strip();
    while (trimmed.length() > 1 && metrics.stringWidth(trimmed + " …") > maxWidth) {
      int cut = trimmed.lastIndexOf(' ');
      trimmed = cut > 0 ? trimmed.substring(0, cut) : trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed.strip() + " …";
  }

  /** Renders a small brand watermark in the top-right corner of a full-frame PNG. */
  public byte[] watermarkPng(int width, int height, String text) {
    String label = text == null || text.isBlank() ? "Yippilo" : text.trim();
    BufferedImage image = canvas(width, height);
    Graphics2D graphics = graphics(image);
    try {
      int fontSize = Math.max(14, height / 40);
      graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, fontSize));
      FontMetrics metrics = graphics.getFontMetrics();
      int margin = Math.max(16, height / 48);
      int x = Math.max(0, width - metrics.stringWidth(label) - margin);
      int y = margin + metrics.getAscent();
      graphics.setColor(new Color(0, 0, 0, 120));
      graphics.drawString(label, x + 1, y + 1);
      graphics.setColor(new Color(255, 255, 255, 190));
      graphics.drawString(label, x, y);
      return png(image);
    } finally {
      graphics.dispose();
    }
  }

  private static BufferedImage canvas(int width, int height) {
    if (width <= 0 || height <= 0) {
      throw new IllegalArgumentException("overlay dimensions must be positive");
    }
    return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
  }

  private static Graphics2D graphics(BufferedImage image) {
    Graphics2D graphics = image.createGraphics();
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    graphics.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    graphics.setRenderingHint(
        RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    return graphics;
  }

  private static List<String> wrap(String text, FontMetrics metrics, int maxWidth) {
    List<String> lines = new ArrayList<>();
    for (String paragraph : text.split("\\R")) {
      String trimmed = paragraph.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      StringBuilder line = new StringBuilder();
      for (String word : trimmed.split("\\s+")) {
        if (line.length() == 0) {
          line.append(word);
          continue;
        }
        String candidate = line + " " + word;
        if (metrics.stringWidth(candidate) <= maxWidth) {
          line.append(' ').append(word);
        } else {
          lines.add(line.toString());
          line.setLength(0);
          line.append(word);
        }
      }
      if (line.length() > 0) {
        lines.add(line.toString());
      }
    }
    if (lines.isEmpty()) {
      lines.add(text.trim());
    }
    return lines;
  }

  private static byte[] png(BufferedImage image) {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    try {
      ImageIO.write(image, "png", output);
    } catch (IOException exception) {
      throw new IllegalStateException("Could not encode the overlay PNG.", exception);
    }
    return output.toByteArray();
  }
}
