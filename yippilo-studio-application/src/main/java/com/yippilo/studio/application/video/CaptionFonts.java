package com.yippilo.studio.application.video;

import com.yippilo.studio.domain.video.CaptionStyleCatalog;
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
 * Bundled caption fonts (FR-VID-007). The app ships OFL-licensed Noto families so captions render
 * identically everywhere and cover scripts the container's DejaVu core does not: Noto Sans and Noto
 * Serif for Latin, Noto Sans Devanagari for Hindi and Noto Sans JP for Japanese.
 *
 * <p>Java2D renders captions from the loaded {@link Font} instances ({@link Font#createFont}) and
 * the same font files are materialised into a directory that libass reads from its {@code fontsdir}
 * for the ASS subtitle pipeline.
 */
public final class CaptionFonts {

  private record Bundled(String resource, String family) {}

  private static final Bundled SANS = new Bundled("fonts/NotoSans-Regular.ttf", "Noto Sans");
  private static final Bundled SANS_BOLD = new Bundled("fonts/NotoSans-Bold.ttf", "Noto Sans");
  private static final Bundled SERIF = new Bundled("fonts/NotoSerif-Regular.ttf", "Noto Serif");
  private static final Bundled DEVANAGARI =
      new Bundled("fonts/NotoSansDevanagari-Regular.ttf", "Noto Sans Devanagari");
  private static final Bundled JAPANESE =
      new Bundled("fonts/NotoSansJP-Regular.ttf", "Noto Sans JP");

  private static final List<Bundled> ALL = List.of(SANS, SANS_BOLD, SERIF, DEVANAGARI, JAPANESE);

  private static final Map<String, Font> LOADED = new ConcurrentHashMap<>();
  private static volatile boolean registered;

  private CaptionFonts() {}

  /**
   * The family a text needs: Devanagari for Hindi, Japanese for kana/kanji, otherwise the style's
   * Sans or Serif choice. Used by both the libass style and the Java2D layout measurement.
   */
  public static String familyFor(String text, CaptionStyleCatalog.Family family) {
    if (text != null) {
      for (int index = 0; index < text.length(); index++) {
        char ch = text.charAt(index);
        if (ch >= 0x0900 && ch <= 0x097F) {
          return "Noto Sans Devanagari";
        }
        if ((ch >= 0x3040 && ch <= 0x30FF)
            || (ch >= 0x4E00 && ch <= 0x9FFF)
            || (ch >= 0xFF66 && ch <= 0xFF9F)) {
          return "Noto Sans JP";
        }
      }
    }
    return family == CaptionStyleCatalog.Family.SERIF && available(SERIF)
        ? "Noto Serif"
        : "Noto Sans";
  }

  /** The bundled AWT font for a caption text, or the logical default when a font is missing. */
  public static Font awtFont(
      String text, CaptionStyleCatalog.Family family, boolean bold, boolean italic, int size) {
    String familyName = familyFor(text, family);
    Bundled bundled = bundledForFamily(familyName, bold);
    if (bundled == null) {
      int style = (bold ? Font.BOLD : Font.PLAIN) | (italic ? Font.ITALIC : Font.PLAIN);
      return new Font(
          family == CaptionStyleCatalog.Family.SERIF ? Font.SERIF : Font.SANS_SERIF, style, size);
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

  private static Bundled bundledForFamily(String familyName, boolean bold) {
    if ("Noto Sans".equalsIgnoreCase(familyName) && bold && available(SANS_BOLD)) {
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
