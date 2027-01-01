package com.yippilo.studio.application.video;

import com.yippilo.studio.domain.video.CaptionStyleCatalog;
import com.yippilo.studio.domain.video.CaptionStyleCatalog.CaptionStyleSpec;
import com.yippilo.studio.domain.video.SubtitleStyle;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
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
 *
 * <p>Captions are never ellipsized: {@link #captionFits} tells the caption planner whether a cue
 * fits the frame within {@value #MAX_CAPTION_LINES} lines using the real caption font, and the
 * planner splits an oversized cue into two cues instead of shortening it.
 */
public final class TextOverlayRenderer {

  /** Caption block height limit: captions stay within two lines and never ellipsize. */
  static final int MAX_CAPTION_LINES = 2;

  /**
   * Captions stay above the bottom {@value #SAFE_BOTTOM_RATIO} of the frame: short-form platforms
   * overlay the username, description and audio ticker across that zone, so anything lower is
   * covered in the published video.
   */
  static final double SAFE_BOTTOM_RATIO = 0.16;

  private static final int FONT_STEP = 8;
  private static final int MIN_FONT_STEP = 64;
  private static final int ABSOLUTE_MIN_FONT_SIZE = 20;

  /** Branded welcome/closing frame palette: dark gradient with the studio accent colour. */
  private static final Color BRAND_BACKGROUND_TOP = new Color(0x16, 0x16, 0x20);

  private static final Color BRAND_BACKGROUND_BOTTOM = new Color(0x08, 0x08, 0x0D);
  private static final Color BRAND_ACCENT = new Color(0x7C, 0x5C, 0xFF);

  /**
   * Welcome-frame sizing. The welcome frame is a title card: the brand name takes at most {@value
   * #INTRO_NAME_WIDTH_RATIO} of the frame width and a font size of at most {@code height / }{@value
   * #INTRO_NAME_MAX_SIZE_DIVISOR}, and the logo at most {@value #INTRO_LOGO_WIDTH_RATIO} of the
   * width and {@value #INTRO_LOGO_HEIGHT_RATIO} of the height, so neither fills the frame the way
   * the first cut did.
   */
  private static final double INTRO_NAME_WIDTH_RATIO = 0.55;

  private static final int INTRO_NAME_MAX_SIZE_DIVISOR = 12;
  private static final double INTRO_LOGO_WIDTH_RATIO = 0.28;
  private static final double INTRO_LOGO_HEIGHT_RATIO = 0.14;

  /** Chosen font size and wrapped lines for a caption text inside the caption band. */
  private record CaptionLayout(Font font, FontMetrics metrics, int fontSize, List<String> lines) {}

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

  /**
   * True when the text fits the caption band within {@value #MAX_CAPTION_LINES} lines at some font
   * size the renderer is willing to draw. The caption planner uses this to split a cue into two
   * cues instead of letting the renderer drop words.
   */
  public boolean captionFits(
      int width, int frameHeight, String text, CaptionStyleCatalog.CaptionStyleSpec spec) {
    if (text == null || text.isBlank()) {
      return true;
    }
    return layout(width, frameHeight, text, spec).lines().size() <= MAX_CAPTION_LINES;
  }

  /** Renders a caption block (or word-by-word styled line) near the bottom of a full-frame PNG. */
  public byte[] subtitlePng(int width, int height, String text, SubtitleStyle style) {
    return renderCaption(width, height, 0, text, CaptionStyleCatalog.resolve(null, style));
  }

  /** Renders a caption with an explicit (journey) caption style into a full-frame PNG. */
  public byte[] subtitlePng(int width, int height, String text, CaptionStyleSpec spec) {
    return renderCaption(width, height, 0, text, spec);
  }

  /**
   * Renders the caption into a band-sized PNG ({@code width × (height - captionBandTop(height))})
   * that the renderer overlays at {@link #captionBandTop(int)} — identical pixels to the full-frame
   * overlay at a fraction of the memory and decode cost.
   */
  public byte[] captionBandPng(int width, int frameHeight, String text, SubtitleStyle style) {
    return renderCaption(
        width,
        frameHeight,
        captionBandTop(frameHeight),
        text,
        CaptionStyleCatalog.resolve(null, style));
  }

  /**
   * Renders the caption into a band-sized PNG using a resolved caption style (the journey caption
   * style, or the default look when the project has none).
   */
  public byte[] captionBandPng(int width, int frameHeight, String text, CaptionStyleSpec spec) {
    return renderCaption(width, frameHeight, captionBandTop(frameHeight), text, spec);
  }

  private byte[] renderCaption(
      int width, int height, int offsetY, String text, CaptionStyleSpec spec) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("subtitle text is required");
    }
    BufferedImage image = canvas(width, Math.max(1, height - offsetY));
    Graphics2D graphics = graphics(image);
    try {
      boolean wordByWord = spec.wordByWord();
      String rendered = spec.uppercase() ? text.trim().toUpperCase(Locale.ROOT) : text.trim();
      int padding = Math.max(12, height / 72);
      int horizontalMargin = Math.max(padding + 4, width / 10);
      CaptionLayout layout = layout(width, height, rendered, spec);
      graphics.setFont(layout.font());
      FontMetrics metrics = layout.metrics();
      List<String> lines = layout.lines();
      int fontSize = layout.fontSize();
      int lineHeight = metrics.getHeight();
      int bottomMargin = Math.max(padding * 2, (int) Math.round(height * SAFE_BOTTOM_RATIO));
      int blockHeight = lines.size() * lineHeight;
      int textWidth = 0;
      for (String line : lines) {
        textWidth = Math.max(textWidth, metrics.stringWidth(line));
      }
      int boxWidth = Math.min(textWidth + padding * 2, width - horizontalMargin * 2);
      int blockTopAbs =
          Math.max(padding, height - bottomMargin - blockHeight - (spec.box() ? padding * 2 : 0));
      int boxY = Math.max(0, blockTopAbs - offsetY);
      if (spec.box()) {
        int boxX = Math.max(horizontalMargin, (width - boxWidth) / 2);
        graphics.setColor(new Color(0, 0, 0, 150));
        graphics.fillRoundRect(
            boxX, boxY, boxWidth, blockHeight + padding * 2, padding * 2, padding * 2);
      }
      if (spec.accentColor() != null) {
        // A short vertical bar above the caption, like the "Red Highlight" style sample.
        int barWidth = Math.max(4, Math.round(fontSize * 0.16f));
        int barHeight = Math.max(10, Math.round(fontSize * 0.55f));
        int gap = Math.max(6, padding / 2);
        int barX = width / 2 - barWidth / 2;
        int barY = Math.max(0, boxY - (spec.box() ? padding : 0) - gap - barHeight);
        graphics.setColor(new Color(spec.accentColor()));
        graphics.fillRoundRect(barX, barY, barWidth, barHeight, barWidth, barWidth);
      }
      int y = boxY + (spec.box() ? padding : 0) + metrics.getAscent();
      for (String line : lines) {
        int lineX = Math.max(horizontalMargin, (width - metrics.stringWidth(line)) / 2);
        drawCaptionLine(graphics, metrics, line, lineX, y, spec, fontSize);
        y += lineHeight;
      }
      return png(image);
    } finally {
      graphics.dispose();
    }
  }

  /**
   * Picks the largest font (from 100% down to {@value #MIN_FONT_STEP}% of the base size) at which
   * the text wraps into at most {@value #MAX_CAPTION_LINES} lines. The text is never shortened:
   * when even the smallest step needs more lines the smallest font is used and every word is still
   * drawn (the caption planner has normally split such a cue into two cues by then).
   */
  private CaptionLayout layout(int width, int frameHeight, String text, CaptionStyleSpec spec) {
    boolean wordByWord = spec.wordByWord();
    double baseFontSize =
        (wordByWord ? Math.max(24.0, frameHeight / 16.0) : Math.max(20.0, frameHeight / 22.0))
            * Math.max(0.5, spec.sizeFactor());
    int padding = Math.max(12, frameHeight / 72);
    int horizontalMargin = Math.max(padding + 4, width / 10);
    int maxTextWidth = Math.max(120, width - horizontalMargin * 2);
    BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
    Graphics2D scratchGraphics = scratch.createGraphics();
    try {
      scratchGraphics.setRenderingHint(
          RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      int fontSize = Math.max(ABSOLUTE_MIN_FONT_SIZE, (int) Math.round(baseFontSize));
      java.awt.Font font = null;
      FontMetrics metrics = null;
      List<String> lines = List.of();
      // Shrink the font until every word fits, so captions stay complete and readable on a phone.
      for (int step = 100; step >= MIN_FONT_STEP; step -= FONT_STEP) {
        fontSize = Math.max(ABSOLUTE_MIN_FONT_SIZE, (int) Math.round(baseFontSize * step / 100.0));
        font = CaptionFonts.awtFont(text, spec.typeface(), spec.bold(), spec.italic(), fontSize);
        scratchGraphics.setFont(font);
        metrics = scratchGraphics.getFontMetrics();
        lines = wrap(text, metrics, maxTextWidth);
        if (lines.size() <= MAX_CAPTION_LINES) {
          break;
        }
      }
      return new CaptionLayout(font, metrics, fontSize, lines);
    } finally {
      scratchGraphics.dispose();
    }
  }

  /** Draws one caption line with the style's pill, glow, shadow, stroke and fill. */
  private static void drawCaptionLine(
      Graphics2D graphics,
      FontMetrics metrics,
      String line,
      int lineX,
      int baseline,
      CaptionStyleSpec spec,
      int fontSize) {
    int space = line.indexOf(' ');
    if (spec.pillColor() != null && space > 0) {
      String firstWord = line.substring(0, space);
      String rest = line.substring(space);
      int firstWidth = metrics.stringWidth(firstWord);
      int padX = Math.max(4, Math.round(fontSize * 0.18f));
      int padY = Math.max(3, Math.round(fontSize * 0.12f));
      int pillX = Math.max(0, lineX - padX);
      int pillY = baseline - metrics.getAscent() - padY;
      int pillWidth = firstWidth + padX * 2;
      int pillHeight = metrics.getHeight() + padY;
      graphics.setColor(new Color(spec.pillColor()));
      graphics.fillRoundRect(pillX, pillY, pillWidth, pillHeight, fontSize / 2, fontSize / 2);
      int pillText = spec.pillTextColor() == null ? spec.textColor() : spec.pillTextColor();
      drawStyledText(graphics, firstWord, lineX, baseline, pillText, spec, fontSize);
      drawStyledText(
          graphics, rest, lineX + firstWidth, baseline, spec.textColor(), spec, fontSize);
      return;
    }
    drawStyledText(graphics, line, lineX, baseline, spec.textColor(), spec, fontSize);
  }

  /** Draws text with the optional glow, hard shadow and outline before the fill colour. */
  private static void drawStyledText(
      Graphics2D graphics,
      String text,
      int x,
      int y,
      int fillColor,
      CaptionStyleSpec spec,
      int fontSize) {
    if (spec.glow()) {
      int glowOffset = Math.max(2, Math.round(fontSize * 0.05f));
      graphics.setColor(new Color(255, 255, 255, 80));
      graphics.drawString(text, x - glowOffset, y);
      graphics.drawString(text, x + glowOffset, y);
      graphics.drawString(text, x, y - glowOffset);
      graphics.drawString(text, x, y + glowOffset);
    }
    if (spec.shadow()) {
      int shadowOffset = Math.max(2, Math.round(fontSize * 0.06f));
      graphics.setColor(new Color(0, 0, 0, 200));
      graphics.drawString(text, x + shadowOffset, y + shadowOffset);
    }
    if (spec.strokeColor() != null && spec.strokeRatio() > 0) {
      int stroke = Math.max(1, Math.round(fontSize * (float) spec.strokeRatio()));
      graphics.setColor(new Color(spec.strokeColor()));
      int limit = stroke * stroke + stroke;
      for (int dx = -stroke; dx <= stroke; dx++) {
        for (int dy = -stroke; dy <= stroke; dy++) {
          if (dx == 0 && dy == 0) {
            continue;
          }
          if (dx * dx + dy * dy > limit) {
            continue;
          }
          graphics.drawString(text, x + dx, y + dy);
        }
      }
    }
    graphics.setColor(new Color(fillColor));
    graphics.drawString(text, x, y);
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

  /**
   * Renders the branded welcome frame: an opaque full-frame image with the brand logo (when one was
   * uploaded) above the brand name, both centred. The logo is scaled to fit without being cropped
   * and never covers the name. Both stay well inside the frame — see {@link
   * #INTRO_NAME_WIDTH_RATIO} and the logo ratios.
   */
  public byte[] brandIntroPng(int width, int height, String brandName, byte[] logoImageBytes) {
    String label = requireBrandName(brandName);
    BufferedImage image = brandCanvas(width, height);
    Graphics2D graphics = graphics(image);
    try {
      int centerX = width / 2;
      int accentHeight = Math.max(4, height / 220);
      int nameSize =
          fitFontSize(
              graphics,
              label,
              Font.BOLD,
              (int) (width * INTRO_NAME_WIDTH_RATIO),
              height / INTRO_NAME_MAX_SIZE_DIVISOR);
      Font nameFont = new Font(Font.SANS_SERIF, Font.BOLD, nameSize);
      graphics.setFont(nameFont);
      FontMetrics nameMetrics = graphics.getFontMetrics();
      int nameHeight = nameMetrics.getHeight();

      BufferedImage logo = decodeImage(logoImageBytes);
      int logoHeight = 0;
      int logoWidth = 0;
      int gap = Math.max(24, height / 26);
      if (logo != null) {
        double scale =
            Math.min(
                (width * INTRO_LOGO_WIDTH_RATIO) / logo.getWidth(),
                (height * INTRO_LOGO_HEIGHT_RATIO) / logo.getHeight());
        logoWidth = Math.max(1, (int) Math.round(logo.getWidth() * scale));
        logoHeight = Math.max(1, (int) Math.round(logo.getHeight() * scale));
      }
      int block = logoHeight + (logoHeight > 0 ? gap : 0) + nameHeight + accentHeight + gap / 2;
      int top = Math.max(0, (height - block) / 2);
      int cursor = top;
      if (logo != null) {
        graphics.drawImage(logo, centerX - logoWidth / 2, cursor, logoWidth, logoHeight, null);
        cursor += logoHeight + gap;
      }
      graphics.setColor(Color.WHITE);
      drawCentered(
          graphics, label, nameFont, nameMetrics, centerX, cursor + nameMetrics.getAscent());
      cursor += nameHeight + gap / 2;
      graphics.setColor(BRAND_ACCENT);
      graphics.fillRoundRect(
          centerX - Math.max(48, width / 8),
          cursor,
          Math.max(96, width / 4),
          accentHeight,
          accentHeight,
          accentHeight);
      return png(image);
    } finally {
      graphics.dispose();
    }
  }

  /**
   * Renders the branded closing frame: "Like &amp; Follow" above the brand name, centred on an
   * opaque full-frame image. Both lines are sized to the frame: the call to action is measured and
   * drawn with its own font, so it never inherits the brand name's much larger one and runs off the
   * sides of the frame.
   */
  public byte[] brandOutroPng(int width, int height, String brandName) {
    String label = requireBrandName(brandName);
    String callToAction = "LIKE & FOLLOW";
    BufferedImage image = brandCanvas(width, height);
    Graphics2D graphics = graphics(image);
    try {
      int centerX = width / 2;
      int accentHeight = Math.max(4, height / 220);
      int maxTextWidth = (int) (width * 0.86);
      int maxCtaSize = Math.max(18, (int) Math.round(height * 0.038));
      int ctaSize = fitFontSize(graphics, callToAction, Font.BOLD, maxTextWidth, maxCtaSize);
      Font ctaFont = new Font(Font.SANS_SERIF, Font.BOLD, ctaSize);
      FontMetrics ctaMetrics = graphics.getFontMetrics(ctaFont);
      int nameSize = fitFontSize(graphics, label, Font.BOLD, maxTextWidth, height / 6);
      Font nameFont = new Font(Font.SANS_SERIF, Font.BOLD, nameSize);
      FontMetrics nameMetrics = graphics.getFontMetrics(nameFont);
      int gap = Math.max(18, height / 32);
      int block = ctaMetrics.getHeight() + gap + nameMetrics.getHeight() + gap / 2 + accentHeight;
      int cursor = Math.max(0, (height - block) / 2);

      graphics.setColor(BRAND_ACCENT);
      drawCentered(
          graphics, callToAction, ctaFont, ctaMetrics, centerX, cursor + ctaMetrics.getAscent());
      cursor += ctaMetrics.getHeight() + gap;
      graphics.setColor(Color.WHITE);
      drawCentered(
          graphics, label, nameFont, nameMetrics, centerX, cursor + nameMetrics.getAscent());
      cursor += nameMetrics.getHeight() + gap / 2;
      graphics.setColor(BRAND_ACCENT);
      graphics.fillRoundRect(
          centerX - Math.max(48, width / 8),
          cursor,
          Math.max(96, width / 4),
          accentHeight,
          accentHeight,
          accentHeight);
      return png(image);
    } finally {
      graphics.dispose();
    }
  }

  private static String requireBrandName(String brandName) {
    if (brandName == null || brandName.isBlank()) {
      throw new IllegalArgumentException("brand name is required for a branded frame");
    }
    return brandName.trim();
  }

  /** Opaque frame background: a dark vertical gradient so the white brand name always reads. */
  private static BufferedImage brandCanvas(int width, int height) {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = image.createGraphics();
    try {
      graphics.setPaint(
          new GradientPaint(0, 0, BRAND_BACKGROUND_TOP, 0, height, BRAND_BACKGROUND_BOTTOM));
      graphics.fillRect(0, 0, width, height);
    } finally {
      graphics.dispose();
    }
    return image;
  }

  /**
   * Draws {@code text} horizontally centred on {@code centerX} at {@code baseline}. The font that
   * belongs to {@code metrics} is set here on purpose: {@code Graphics2D.drawString} paints with
   * whatever font is current, so measuring with one font and drawing with another is how the
   * closing frame's call to action once overran the frame.
   */
  private static void drawCentered(
      Graphics2D graphics, String text, Font font, FontMetrics metrics, int centerX, int baseline) {
    graphics.setFont(font);
    graphics.drawString(text, centerX - metrics.stringWidth(text) / 2, baseline);
  }

  /** Largest bold font size (up to {@code maxSize}) at which the text fits {@code maxWidth}. */
  private static int fitFontSize(
      Graphics2D graphics, String text, int style, int maxWidth, int maxSize) {
    int size = Math.max(ABSOLUTE_MIN_FONT_SIZE, maxSize);
    while (size > ABSOLUTE_MIN_FONT_SIZE) {
      Font font = new Font(Font.SANS_SERIF, style, size);
      if (graphics.getFontMetrics(font).stringWidth(text) <= maxWidth) {
        return size;
      }
      size -= FONT_STEP;
    }
    return ABSOLUTE_MIN_FONT_SIZE;
  }

  private static BufferedImage decodeImage(byte[] bytes) {
    if (bytes == null || bytes.length == 0) {
      return null;
    }
    try {
      return ImageIO.read(new ByteArrayInputStream(bytes));
    } catch (IOException | RuntimeException exception) {
      return null;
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
