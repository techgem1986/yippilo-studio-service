package com.yippilo.studio.application.video;

import com.yippilo.studio.domain.video.CaptionStyleCatalog.CaptionStyleSpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes an ASS (Advanced SubStation Alpha) subtitle file for libass (FR-VID-007).
 *
 * <p>One file carries every caption cue of the whole timeline instead of hundreds of PNG overlays:
 * libass shapes the text with the style's bundled caption face and draws the active word in the
 * highlight colour. A cue is emitted as one Dialogue event per active word, so the spoken word is
 * highlighted inside its phrase. Text is escaped strictly (braces would open override blocks,
 * backslashes start escapes and newlines break the event).
 */
public final class AssSubtitleWriter {

  /** One timed word inside a cue, in seconds on the video timeline. */
  public record TimedWord(String text, BigDecimal startSeconds, BigDecimal endSeconds) {}

  /** One timed caption cue; {@code words} is empty when only the cue window is known. */
  public record TimedCue(
      String text, BigDecimal startSeconds, BigDecimal endSeconds, List<TimedWord> words) {

    public TimedCue {
      words = words == null ? List.of() : List.copyOf(words);
    }
  }

  /** Highlight colour of the active word when the style defines no accent or pill colour. */
  static final int DEFAULT_HIGHLIGHT = 0xFFD400;

  private AssSubtitleWriter() {}

  /**
   * Renders the ASS document for the whole timeline.
   *
   * @param cues caption cues with absolute (video timeline) times
   * @param style resolved caption style
   * @param width frame width in pixels
   * @param height frame height in pixels
   * @param title optional opening title card (blank for none)
   * @param titleEndSeconds end of the title card, or null for none
   */
  public static String write(
      List<TimedCue> cues,
      CaptionStyleSpec style,
      int width,
      int height,
      String title,
      BigDecimal titleEndSeconds) {
    return write(cues, style, width, height, title, BigDecimal.ZERO, titleEndSeconds);
  }

  /**
   * Writes the ASS document with the opening title card starting at {@code titleStartSeconds}: a
   * branded render opens with its welcome frame, so the title belongs over the first scene rather
   * than on top of the brand frame.
   */
  public static String write(
      List<TimedCue> cues,
      CaptionStyleSpec style,
      int width,
      int height,
      String title,
      BigDecimal titleStartSeconds,
      BigDecimal titleEndSeconds) {
    StringBuilder out = new StringBuilder(2048);
    out.append("[Script Info]\n");
    out.append("ScriptType: v4.00+\n");
    out.append("WrapStyle: 0\n");
    out.append("ScaledBorderAndShadow: yes\n");
    out.append("PlayResX: ").append(width).append('\n');
    out.append("PlayResY: ").append(height).append('\n');
    out.append('\n');
    out.append("[V4+ Styles]\n");
    out.append(
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour,"
            + " BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle,"
            + " BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n");
    appendCaptionStyle(out, style, width, height);
    appendTitleStyle(out, style, width, height, title);
    out.append('\n');
    out.append("[Events]\n");
    out.append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
    if (title != null
        && !title.isBlank()
        && titleEndSeconds != null
        && titleEndSeconds.signum() > 0) {
      out.append("Dialogue: 0,")
          .append(assTime(titleStartSeconds == null ? BigDecimal.ZERO : titleStartSeconds))
          .append(',')
          .append(assTime(titleEndSeconds))
          .append(",Title,,0,0,0,,{\\fn")
          .append(CaptionFonts.familyFor(title, style.typeface()))
          .append('}')
          .append(escape(title))
          .append('\n');
    }
    for (TimedCue cue : cues) {
      appendCue(out, cue, style);
    }
    return out.toString();
  }

  /**
   * The ASS {@code Bold} flag. Only a typeface with a bold companion file (Noto Sans) may be
   * emboldened by libass; the single-weight display faces already carry their weight, so asking for
   * more would smear them.
   */
  private static String assBold(boolean bold, CaptionStyleSpec style) {
    return bold && CaptionFonts.hasBoldFace(style.typeface()) ? "-1" : "0";
  }

  private static void appendCaptionStyle(
      StringBuilder out, CaptionStyleSpec style, int width, int height) {
    int fontSize = (int) Math.max(16, Math.round(baseFontSize(style, height)));
    int marginLr = Math.max(12, width / 10);
    int marginV = Math.max(12, height * 16 / 100);
    int outline = 0;
    String outlineColour = colour(0x000000);
    if (style.box()) {
      outline = Math.max(4, Math.round(fontSize * 0.18f));
      outlineColour = "&H80000000";
    } else if (style.strokeColor() != null && style.strokeRatio() > 0) {
      outline = Math.max(1, Math.round(fontSize * (float) style.strokeRatio()));
      outlineColour = colour(style.strokeColor());
    }
    int shadow = style.shadow() ? Math.max(2, Math.round(fontSize * 0.06f)) : 0;
    out.append("Style: Caption,")
        .append(CaptionFonts.familyFor("", style.typeface()))
        .append(',')
        .append(fontSize)
        .append(',')
        .append(colour(style.textColor()))
        .append(',')
        .append(colour(highlightColor(style)))
        .append(',')
        .append(outlineColour)
        .append(",&H80000000,")
        .append(assBold(style.bold(), style))
        .append(',')
        .append(style.italic() ? "-1" : "0")
        .append(",0,0,100,100,0,0,")
        .append(style.box() ? 3 : 1)
        .append(',')
        .append(outline)
        .append(',')
        .append(shadow)
        .append(",2,")
        .append(marginLr)
        .append(',')
        .append(marginLr)
        .append(',')
        .append(marginV)
        .append(",1\n");
  }

  private static void appendTitleStyle(
      StringBuilder out, CaptionStyleSpec style, int width, int height, String title) {
    int titleSize = (int) Math.max(24, Math.round(height / 8.0));
    int marginLr = Math.max(12, width / 10);
    out.append("Style: Title,")
        .append(CaptionFonts.familyFor(title, style.typeface()))
        .append(',')
        .append(titleSize)
        .append(',')
        .append(colour(style.textColor()))
        .append(',')
        .append(colour(highlightColor(style)))
        .append(",&H00000000,&H80000000,")
        .append(assBold(true, style))
        .append(",0,0,0,100,100,0,0,1,")
        .append(Math.max(2, Math.round(titleSize * 0.06f)))
        .append(',')
        .append(Math.max(2, Math.round(titleSize * 0.04f)))
        .append(",8,")
        .append(marginLr)
        .append(',')
        .append(marginLr)
        .append(',')
        .append(Math.max(24, height / 10))
        .append(",1\n");
  }

  private static void appendCue(StringBuilder out, TimedCue cue, CaptionStyleSpec style) {
    if (cue == null || cue.text() == null || cue.text().isBlank()) {
      return;
    }
    String text = escape(cue.text());
    String fontTag = "{\\fn" + CaptionFonts.familyFor(cue.text(), style.typeface()) + "}";
    List<String> words = inlineWords(cue, text);
    if (words.size() <= 1) {
      dialogue(out, cue.startSeconds(), cue.endSeconds(), fontTag + text);
      return;
    }
    // One event per active word: the spoken word is highlighted inside its phrase.
    for (int index = 0; index < words.size(); index++) {
      BigDecimal start = index == 0 ? cue.startSeconds() : cue.words().get(index).startSeconds();
      BigDecimal end =
          index + 1 >= words.size() ? cue.endSeconds() : cue.words().get(index + 1).startSeconds();
      if (end.compareTo(start) <= 0) {
        end = cue.endSeconds();
      }
      StringBuilder phrase = new StringBuilder();
      for (int wordIndex = 0; wordIndex < words.size(); wordIndex++) {
        if (wordIndex > 0) {
          phrase.append(' ');
        }
        if (wordIndex == index) {
          phrase
              .append("{\\1c")
              .append(highlightTag(style))
              .append('}')
              .append(words.get(wordIndex))
              .append("{\\1c")
              .append(highlightTagColour(style.textColor()))
              .append('}');
        } else {
          phrase.append(words.get(wordIndex));
        }
      }
      dialogue(out, start, end, fontTag + phrase);
    }
  }

  private static void dialogue(StringBuilder out, BigDecimal start, BigDecimal end, String text) {
    if (end == null || start == null || end.compareTo(start) <= 0) {
      return;
    }
    out.append("Dialogue: 0,")
        .append(assTime(start))
        .append(',')
        .append(assTime(end))
        .append(",Caption,,0,0,0,,")
        .append(text)
        .append('\n');
  }

  /** The cue words in order; without word timings the whole cue text is a single word. */
  private static List<String> inlineWords(TimedCue cue, String escapedText) {
    if (cue.words().isEmpty()) {
      return List.of(escapedText);
    }
    List<String> words = new ArrayList<>(cue.words().size());
    for (TimedWord word : cue.words()) {
      if (word.text() != null && !word.text().isBlank()) {
        words.add(escape(word.text()));
      }
    }
    return words.isEmpty() ? List.of(escapedText) : words;
  }

  /** ASS heading time {@code H:MM:SS.cc}. */
  static String assTime(BigDecimal seconds) {
    long centis =
        Math.max(0, seconds.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValue());
    long hours = centis / 360_000L;
    long minutes = (centis % 360_000L) / 6_000L;
    long secs = (centis % 6_000L) / 100L;
    long hundredths = centis % 100L;
    return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", hours, minutes, secs, hundredths);
  }

  /** ASS colours are {@code &HAABBGGRR} (alpha 00 = opaque, blue-green-red byte order). */
  static String colour(int rgb) {
    int r = (rgb >> 16) & 0xFF;
    int g = (rgb >> 8) & 0xFF;
    int b = rgb & 0xFF;
    return String.format(Locale.ROOT, "&H00%02X%02X%02X", b, g, r);
  }

  /**
   * The inline {@code \1c} override colour: {@code &HBBGGRR&} (no alpha byte, which is only allowed
   * in the style line).
   */
  private static String highlightTag(CaptionStyleSpec style) {
    return bgr(highlightColor(style));
  }

  private static String highlightTagColour(int rgb) {
    return bgr(rgb);
  }

  private static String bgr(int rgb) {
    // colour() returns &H00BBGGRR; strip the leading &H00 and close with &.
    return "&H" + colour(rgb).substring(4) + "&";
  }

  /** Replaces braces, backslashes and line breaks so user text can never break the ASS syntax. */
  static String escape(String text) {
    if (text == null) {
      return "";
    }
    String normalized = text.replaceAll("[\\r\\n]+", " ").strip();
    StringBuilder out = new StringBuilder(normalized.length());
    for (int index = 0; index < normalized.length(); index++) {
      char ch = normalized.charAt(index);
      switch (ch) {
        case '{' -> out.append('(');
        case '}' -> out.append(')');
        case '\\' -> out.append('/');
        default -> out.append(ch);
      }
    }
    return out.toString();
  }

  static int highlightColor(CaptionStyleSpec style) {
    if (style.accentColor() != null) {
      return style.accentColor();
    }
    if (style.pillColor() != null) {
      return style.pillColor();
    }
    return DEFAULT_HIGHLIGHT;
  }

  private static double baseFontSize(CaptionStyleSpec style, int frameHeight) {
    double base =
        style.wordByWord()
            ? Math.max(24.0, frameHeight / 16.0)
            : Math.max(20.0, frameHeight / 22.0);
    return base * Math.max(0.5, style.sizeFactor());
  }
}
