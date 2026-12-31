package com.yippilo.studio.application.video;

import com.yippilo.studio.domain.video.CaptionStyleCatalog.Typeface;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bundled caption fonts (FR-VID-007). Two groups of licences-clean faces ship with the app so
 * captions render identically everywhere:
 *
 * <ul>
 *   <li>the script families the container's DejaVu core does not cover — Noto Sans and Noto Serif
 *       for Latin, Noto Sans Devanagari for Hindi and Noto Sans JP for Japanese;
 *   <li>the display faces the journey's caption styles are named for (Poppins Black, Montserrat
 *       Black, DM Sans Black, Oswald Bold, Cormorant Garamond SemiBold, Press Start 2P, Luckiest
 *       Guy, Inter, Inter ExtraBold, Gelasio) — the same faces the style cards preview.
 * </ul>
 *
 * <p>Each face is a single static weight whose internal family name is what libass matches an ASS
 * {@code Fontname} against and what AWT reports, so {@link #familyFor} returns exactly that name.
 * Java2D renders captions from the loaded {@link Font} instances ({@link Font#createFont}) and the
 * same font files are materialised into a directory that libass reads from its {@code fontsdir} for
 * the ASS subtitle pipeline.
 */
public final class CaptionFonts {

  private record Bundled(String resource, String family) {}

  private static final Bundled SANS =
      new Bundled("fonts/NotoSans-Regular.ttf", Typeface.SANS.familyName());
  private static final Bundled SANS_BOLD =
      new Bundled("fonts/NotoSans-Bold.ttf", Typeface.SANS.familyName());
  private static final Bundled SERIF =
      new Bundled("fonts/NotoSerif-Regular.ttf", Typeface.SERIF.familyName());
  private static final Bundled DEVANAGARI =
      new Bundled("fonts/NotoSansDevanagari-Regular.ttf", "Noto Sans Devanagari");
  private static final Bundled JAPANESE =
      new Bundled("fonts/NotoSansJP-Regular.ttf", "Noto Sans JP");

  private static final Bundled POPPINS_BLACK =
      new Bundled("fonts/Poppins-Black.ttf", Typeface.POPPINS_BLACK.familyName());
  private static final Bundled MONTSERRAT_BLACK =
      new Bundled("fonts/Montserrat-Black.ttf", Typeface.MONTSERRAT_BLACK.familyName());
  private static final Bundled DM_SANS_BLACK =
      new Bundled("fonts/DMSans-Black.ttf", Typeface.DM_SANS_BLACK.familyName());
  private static final Bundled OSWALD_BOLD =
      new Bundled("fonts/Oswald-Bold.ttf", Typeface.OSWALD_BOLD.familyName());
  private static final Bundled CORMORANT_GARAMOND_SEMIBOLD =
      new Bundled(
          "fonts/CormorantGaramond-SemiBold.ttf",
          Typeface.CORMORANT_GARAMOND_SEMIBOLD.familyName());
  private static final Bundled PRESS_START_2P =
      new Bundled("fonts/PressStart2P-Regular.ttf", Typeface.PRESS_START_2P.familyName());
  private static final Bundled LUCKIEST_GUY =
      new Bundled("fonts/LuckiestGuy-Regular.ttf", Typeface.LUCKIEST_GUY.familyName());
  private static final Bundled INTER =
      new Bundled("fonts/Inter-Regular.ttf", Typeface.INTER.familyName());
  private static final Bundled INTER_EXTRABOLD =
      new Bundled("fonts/Inter-ExtraBold.ttf", Typeface.INTER_EXTRABOLD.familyName());
  private static final Bundled GELASIO =
      new Bundled("fonts/Gelasio-Regular.ttf", Typeface.GELASIO.familyName());

  /** The face behind each caption typeface; the script families carry the fallbacks. */
  private static final Map<Typeface, Bundled> BY_TYPEFACE =
      Map.ofEntries(
          Map.entry(Typeface.SANS, SANS),
          Map.entry(Typeface.SERIF, SERIF),
          Map.entry(Typeface.POPPINS_BLACK, POPPINS_BLACK),
          Map.entry(Typeface.MONTSERRAT_BLACK, MONTSERRAT_BLACK),
          Map.entry(Typeface.DM_SANS_BLACK, DM_SANS_BLACK),
          Map.entry(Typeface.OSWALD_BOLD, OSWALD_BOLD),
          Map.entry(Typeface.CORMORANT_GARAMOND_SEMIBOLD, CORMORANT_GARAMOND_SEMIBOLD),
          Map.entry(Typeface.PRESS_START_2P, PRESS_START_2P),
          Map.entry(Typeface.LUCKIEST_GUY, LUCKIEST_GUY),
          Map.entry(Typeface.INTER, INTER),
          Map.entry(Typeface.INTER_EXTRABOLD, INTER_EXTRABOLD),
          Map.entry(Typeface.GELASIO, GELASIO));

  private static final List<Bundled> ALL =
      List.of(
          SANS,
          SANS_BOLD,
          SERIF,
          DEVANAGARI,
          JAPANESE,
          POPPINS_BLACK,
          MONTSERRAT_BLACK,
          DM_SANS_BLACK,
          OSWALD_BOLD,
          CORMORANT_GARAMOND_SEMIBOLD,
          PRESS_START_2P,
          LUCKIEST_GUY,
          INTER,
          INTER_EXTRABOLD,
          GELASIO);

  private static final Map<String, Font> LOADED = new ConcurrentHashMap<>();
  private static volatile boolean registered;

  private CaptionFonts() {}

  /**
   * The family a text needs: Devanagari for Hindi, Japanese for kana/kanji, otherwise the style's
   * bundled display face — or Noto Sans/Noto Serif when that face is not packaged. Used by both the
   * libass style and the Java2D layout measurement.
   */
  public static String familyFor(String text, Typeface typeface) {
    String script = scriptFamily(text);
    if (script != null) {
      return script;
    }
    Bundled bundled = bundledFor(typeface);
    if (bundled != null) {
      return bundled.family();
    }
    return typeface.serif() && available(SERIF) ? SERIF.family() : SANS.family();
  }

  /**
   * True when a typeface ships a separate bold file. The display faces are single-weight — their
   * one file already carries the weight — so a bold request must stay a style flag and never turn
   * into synthetic emboldening in libass or AWT.
   */
  public static boolean hasBoldFace(Typeface typeface) {
    return typeface == Typeface.SANS && available(SANS_BOLD);
  }

  /** The bundled AWT font for a caption text, or the logical default when a font is missing. */
  public static Font awtFont(
      String text, Typeface typeface, boolean bold, boolean italic, int size) {
    String familyName = familyFor(text, typeface);
    Bundled bundled = bundledForFamily(familyName, bold);
    if (bundled == null) {
      int style = (bold ? Font.BOLD : Font.PLAIN) | (italic ? Font.ITALIC : Font.PLAIN);
      return new Font(typeface.serif() ? Font.SERIF : Font.SANS_SERIF, style, size);
    }
    Font base = load(bundled);
    if (base == null) {
      return new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size);
    }
    return base.deriveFont(italic ? Font.ITALIC : Font.PLAIN, (float) size);
  }

  /**
   * Writes the bundled font files into {@code dir} so libass can read them from a {@code fontsdir};
   * returns {@code dir}.
   */
  public static Path materialize(Path dir) {
    try {
      Files.createDirectories(dir);
    } catch (IOException exception) {
      throw new IllegalStateException("Could not create the caption fonts directory.", exception);
    }
    for (Bundled font : ALL) {
      if (!available(font)) {
        continue;
      }
      Path target = dir.resolve(Path.of(font.resource()).getFileName().toString());
      if (Files.isRegularFile(target)) {
        continue;
      }
      try (InputStream input =
          CaptionFonts.class.getClassLoader().getResourceAsStream(font.resource())) {
        if (input == null) {
          continue;
        }
        Files.write(target, input.readAllBytes());
      } catch (IOException exception) {
        throw new IllegalStateException("Could not extract a caption font.", exception);
      }
    }
    return dir;
  }

  /** Registers the bundled fonts with AWT once, for callers that look fonts up by family name. */
  public static synchronized void register() {
    if (registered) {
      return;
    }
    registered = true;
    GraphicsEnvironment environment = GraphicsEnvironment.getLocalGraphicsEnvironment();
    for (Bundled font : ALL) {
      Font loaded = load(font);
      if (loaded != null) {
        try {
          environment.registerFont(loaded);
        } catch (RuntimeException ignored) {
          // An already-registered face is harmless.
        }
      }
    }
  }

  /** The script family a caption text needs, or null when the style's own face can draw it. */
  private static String scriptFamily(String text) {
    if (text == null) {
      return null;
    }
    for (int index = 0; index < text.length(); index++) {
      char ch = text.charAt(index);
      if (ch >= 0x0900 && ch <= 0x097F) {
        return DEVANAGARI.family();
      }
      if ((ch >= 0x3040 && ch <= 0x30FF)
          || (ch >= 0x4E00 && ch <= 0x9FFF)
          || (ch >= 0xFF66 && ch <= 0xFF9F)) {
        return JAPANESE.family();
      }
    }
    return null;
  }

  private static Bundled bundledFor(Typeface typeface) {
    Bundled bundled = BY_TYPEFACE.get(typeface);
    return bundled != null && available(bundled) ? bundled : null;
  }

  private static Bundled bundledForFamily(String familyName, boolean bold) {
    if (SANS.family().equalsIgnoreCase(familyName) && bold && available(SANS_BOLD)) {
      return SANS_BOLD;
    }
    for (Bundled font : ALL) {
      if (font.family().equalsIgnoreCase(familyName) && available(font)) {
        return font;
      }
    }
    return null;
  }

  private static boolean available(Bundled font) {
    return CaptionFonts.class.getClassLoader().getResource(font.resource()) != null;
  }

  private static Font load(Bundled bundled) {
    return LOADED.computeIfAbsent(
        bundled.resource(),
        resource -> {
          try (InputStream input =
              CaptionFonts.class.getClassLoader().getResourceAsStream(resource)) {
            if (input == null) {
              return null;
            }
            return Font.createFont(Font.TRUETYPE_FONT, input);
          } catch (IOException | FontFormatException exception) {
            return null;
          }
        });
  }
}
