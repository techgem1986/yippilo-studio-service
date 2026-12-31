package com.yippilo.studio.domain.video;

import com.yippilo.studio.domain.content.JourneyCatalog;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Render definitions for the caption styles the guided journey offers ({@link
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
   * Typeface a caption style is burned in. Every entry maps to a bundled font file in {@code
   * fonts/} (see {@code CaptionFonts}), so the finished video uses the same face the journey's
   * style card previews.
   *
   * @param familyName family name the ASS {@code Fontname} and Java2D look the face up by (the name
   *     inside the font file, which is what libass and AWT match on)
   * @param serif serif faces fall back to Noto Serif, sans faces to Noto Sans, when their file is
   *     not packaged and for scripts the face does not cover
   */
  public enum Typeface {
    SANS("Noto Sans", false),
    SERIF("Noto Serif", true),
    POPPINS_BLACK("Poppins Black", false),
    MONTSERRAT_BLACK("Montserrat Black", false),
    DM_SANS_BLACK("DM Sans Black", false),
    OSWALD_BOLD("Oswald", false),
    CORMORANT_GARAMOND_SEMIBOLD("Cormorant Garamond SemiBold", true),
    PRESS_START_2P("Press Start 2P", false),
    LUCKIEST_GUY("Luckiest Guy", false),
    INTER("Inter", false),
    INTER_EXTRABOLD("Inter ExtraBold", false),
    GELASIO("Gelasio", true);

    private final String familyName;
    private final boolean serif;

    Typeface(String familyName, boolean serif) {
      this.familyName = familyName;
      this.serif = serif;
    }

    public String familyName() {
      return familyName;
    }

    public boolean serif() {
      return serif;
    }
  }

  /**
   * Visual definition of one caption style.
   *
   * @param typeface bundled face the captions are drawn in (the look the style card previews)
   * @param wordByWord caption cues are single words shown one after another (otherwise phrase
   *     blocks)
   * @param uppercase render the caption text in capitals
   * @param bold bold font weight
   * @param italic italic font slant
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
      Typeface typeface,
      boolean wordByWord,
      boolean uppercase,
      boolean bold,
      boolean italic,
      int textColor,
      Integer strokeColor,
      double strokeRatio,
      boolean shadow,
      boolean glow,
      boolean box,
      Integer accentColor,
      Integer pillColor,
      Integer pillTextColor,
      double sizeFactor) {

    /** Generic class of the typeface: the script fallbacks and the logical AWT fonts use it. */
    public Family family() {
      return typeface.serif() ? Family.SERIF : Family.SANS;
    }
  }

  private static final int WHITE = 0xFFFFFF;
  private static final int BLACK = 0x000000;

  /** Original caption look: dark rounded box with bold white text (no named style chosen). */
  public static final CaptionStyleSpec DEFAULT_BLOCK =
      new CaptionStyleSpec(
          "",
          "",
          Typeface.SANS,
          false,
          false,
          true,
          false,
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
          Typeface.SANS,
          true,
          true,
          true,
          false,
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
          Typeface.POPPINS_BLACK,
          true,
          true,
          true,
          false,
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
          Typeface.POPPINS_BLACK,
          true,
          true,
          true,
          false,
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
          Typeface.MONTSERRAT_BLACK,
          false,
          true,
          true,
          false,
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
          Typeface.DM_SANS_BLACK,
          true,
          true,
          true,
          false,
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
          Typeface.OSWALD_BOLD,
          true,
          true,
          true,
          false,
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
          Typeface.LUCKIEST_GUY,
          false,
          true,
          true,
          false,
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
          Typeface.GELASIO,
          false,
          false,
          false,
          false,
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
          Typeface.INTER,
          false,
          false,
          false,
          false,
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
          Typeface.INTER_EXTRABOLD,
          true,
          true,
          true,
          false,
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

  /** Elegant serif look (FacelessReels "Elegant"): soft serif with a deep drop shadow. */
  public static final CaptionStyleSpec ELEGANT =
      new CaptionStyleSpec(
          "elegant",
          "Elegant",
          Typeface.CORMORANT_GARAMOND_SEMIBOLD,
          true,
          false,
          false,
          false,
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

  /** Blocky retro game look (FacelessReels "Pixel"): chunky outlined pixel type. */
  public static final CaptionStyleSpec PIXEL =
      new CaptionStyleSpec(
          "pixel",
          "Pixel",
          Typeface.PRESS_START_2P,
          true,
          true,
          true,
          false,
          WHITE,
          BLACK,
          0.12,
          true,
          false,
          false,
          null,
          null,
          null,
          0.78);

  /** Lowercase modern look (FacelessReels "Clarity"): tight, heavy sans with soft shadows. */
  public static final CaptionStyleSpec CLARITY =
      new CaptionStyleSpec(
          "clarity",
          "Clarity",
          Typeface.INTER_EXTRABOLD,
          true,
          false,
          true,
          false,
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
          SHADOW_POP,
          ELEGANT,
          PIXEL,
          CLARITY);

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
