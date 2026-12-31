package com.yippilo.studio.domain.video;

import com.yippilo.studio.domain.content.JourneyCatalog;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Render definitions for the nine caption styles the guided journey offers ({@link
 * JourneyCatalog#captionStyles()}). The journey stores a caption style id on the series; the
 * automation copies it onto the video project and the renderer resolves it into one of these specs,
 * so the burned-in captions of the finished video really look like the style the creator picked.
 *
 * <p>Projects without a (known) caption style keep the original look through {@link #DEFAULT_BLOCK}
 * / {@link #DEFAULT_WORD_BY_WORD}, selected from the project's {@link SubtitleStyle}.
 */
public final class CaptionStyleCatalog {

  public enum Family {
    SANS,
    SERIF
  }

  /**
   * Visual definition of one caption style.
   *
   * @param wordByWord caption cues are single words shown one after another (otherwise phrase
   *     blocks)
   * @param uppercase render the caption text in capitals
   * @param bold bold font weight
   * @param italic italic font slant
   * @param family font family class
   * @param textColor RGB fill colour
   * @param strokeColor optional RGB outline colour
   * @param strokeRatio outline thickness relative to the font size
   * @param shadow hard black drop shadow
   * @param glow soft white glow behind the text
   * @param box dark rounded backdrop behind the caption
   * @param accentColor optional RGB vertical accent bar above the caption
   * @param pillColor optional RGB pill behind the first word
   * @param pillTextColor RGB text colour inside that pill
   * @param sizeFactor font scale relative to the default caption size
   */
  public record CaptionStyleSpec(
      String id,
      String name,
      boolean wordByWord,
      boolean uppercase,
      boolean bold,
      boolean italic,
      Family family,
      int textColor,
      Integer strokeColor,
      double strokeRatio,
      boolean shadow,
      boolean glow,
      boolean box,
      Integer accentColor,
      Integer pillColor,
      Integer pillTextColor,
      double sizeFactor) {}

  private static final int WHITE = 0xFFFFFF;
  private static final int BLACK = 0x000000;

  /** Original caption look: dark rounded box with bold white text (no named style chosen). */
  public static final CaptionStyleSpec DEFAULT_BLOCK =
      new CaptionStyleSpec(
          "",
          "",
          false,
          false,
          true,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          false,
          false,
          true,
          null,
          null,
          null,
          1.0);

  /** Original word-by-word look: uppercase, larger, dark rounded box. */
  public static final CaptionStyleSpec DEFAULT_WORD_BY_WORD =
      new CaptionStyleSpec(
          "",
          "",
          true,
          true,
          true,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          false,
          false,
          true,
          null,
          null,
          null,
          1.0);

  public static final CaptionStyleSpec BOLD_STROKE =
      new CaptionStyleSpec(
          "bold-stroke",
          "Bold Stroke",
          true,
          true,
          true,
          false,
          Family.SANS,
          WHITE,
          BLACK,
          0.09,
          false,
          false,
          false,
          null,
          null,
          null,
          1.0);

  public static final CaptionStyleSpec RED_HIGHLIGHT =
      new CaptionStyleSpec(
          "red-highlight",
          "Red Highlight",
          true,
          true,
          true,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          0xE11D48,
          null,
          null,
          1.0);

  public static final CaptionStyleSpec SLEEK =
      new CaptionStyleSpec(
          "sleek",
          "Sleek",
          false,
          true,
          true,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          false,
          true,
          false,
          null,
          null,
          null,
          1.0);

  public static final CaptionStyleSpec KARAOKE =
      new CaptionStyleSpec(
          "karaoke",
          "Karaoke",
          true,
          true,
          true,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          null,
          0x7C3AED,
          WHITE,
          1.0);

  public static final CaptionStyleSpec MAJESTIC =
      new CaptionStyleSpec(
          "majestic",
          "Majestic",
          true,
          true,
          true,
          true,
          Family.SERIF,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          null,
          null,
          null,
          1.0);

  public static final CaptionStyleSpec BEAST =
      new CaptionStyleSpec(
          "beast",
          "Beast",
          false,
          true,
          true,
          true,
          Family.SANS,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          null,
          null,
          null,
          0.95);

  public static final CaptionStyleSpec CLASSIC =
      new CaptionStyleSpec(
          "classic",
          "Classic",
          false,
          false,
          false,
          false,
          Family.SERIF,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          null,
          null,
          null,
          1.0);

  public static final CaptionStyleSpec MINIMAL =
      new CaptionStyleSpec(
          "minimal",
          "Minimal",
          false,
          false,
          false,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          null,
          null,
          null,
          0.82);

  public static final CaptionStyleSpec SHADOW_POP =
      new CaptionStyleSpec(
          "shadow-pop",
          "Shadow Pop",
          true,
          true,
          true,
          false,
          Family.SANS,
          WHITE,
          null,
          0.0,
          true,
          false,
          false,
          null,
          null,
          null,
          1.0);

  private static final List<CaptionStyleSpec> STYLES =
      List.of(
          BOLD_STROKE,
          RED_HIGHLIGHT,
          SLEEK,
          KARAOKE,
          MAJESTIC,
          BEAST,
          CLASSIC,
          MINIMAL,
          SHADOW_POP);

  private CaptionStyleCatalog() {}

  public static List<CaptionStyleSpec> styles() {
    return STYLES;
  }

  public static Optional<CaptionStyleSpec> find(String id) {
    if (id == null || id.isBlank()) {
      return Optional.empty();
    }
    String wanted = id.trim().toLowerCase(Locale.ROOT);
    return STYLES.stream().filter(style -> style.id().equals(wanted)).findFirst();
  }

  /** True when the value is one of the named journey caption styles. */
  public static boolean isKnown(String id) {
    return find(id).isPresent();
  }

  /**
   * Effective caption render spec for a project: the named caption style when one is set, otherwise
   * the original look derived from the project's {@link SubtitleStyle}.
   */
  public static CaptionStyleSpec resolve(String captionStyleId, SubtitleStyle subtitleStyle) {
    return find(captionStyleId)
        .orElse(subtitleStyle == SubtitleStyle.WORD_BY_WORD ? DEFAULT_WORD_BY_WORD : DEFAULT_BLOCK);
  }
}
