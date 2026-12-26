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

  /** Renders a caption block (or word-by-word styled line) near the bottom of a full-frame PNG. */
  public byte[] subtitlePng(int width, int height, String text, SubtitleStyle style) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("subtitle text is required");
    }
    BufferedImage image = canvas(width, height);
    Graphics2D graphics = graphics(image);
    try {
      boolean wordByWord = style == SubtitleStyle.WORD_BY_WORD;
      String rendered = wordByWord ? text.trim().toUpperCase(Locale.ROOT) : text.trim();
      int fontSize = wordByWord ? Math.max(24, height / 16) : Math.max(18, height / 22);
      graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, fontSize));
      FontMetrics metrics = graphics.getFontMetrics();
      List<String> lines = wrap(rendered, metrics, (int) (width * 0.84));
      if (lines.size() > 3) {
        lines = new ArrayList<>(lines.subList(0, 3));
        String last = lines.get(2);
        lines.set(2, (last.length() > 1 ? last.substring(0, last.length() - 1) : last) + "…");
      }
      int lineHeight = metrics.getHeight();
      int padding = Math.max(12, height / 72);
      int bottomMargin = Math.max(24, height / 14);
      int blockHeight = lines.size() * lineHeight;
      int boxWidth = 0;
      for (String line : lines) {
        boxWidth = Math.max(boxWidth, metrics.stringWidth(line));
      }
      int boxX = Math.max(padding / 2, (width - boxWidth) / 2 - padding);
      int boxWidthClamped = Math.min(width - padding, boxWidth + padding * 2);
      int boxY = height - bottomMargin - blockHeight - padding * 2;
      graphics.setColor(new Color(0, 0, 0, 150));
      graphics.fillRoundRect(
          boxX, boxY, boxWidthClamped, blockHeight + padding * 2, padding * 2, padding * 2);
      int y = boxY + padding + metrics.getAscent();
      for (String line : lines) {
        int lineX = Math.max(0, (width - metrics.stringWidth(line)) / 2);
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
