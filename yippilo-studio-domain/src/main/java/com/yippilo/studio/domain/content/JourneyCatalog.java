package com.yippilo.studio.domain.content;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Server-side presets for the guided "Create a video" journey (niche → language & voice →
 * background music → art style → caption style → effects → accounts → series details). The studio
 * UI renders these lists through {@code GET /api/v1/journey/options}; a series stores the chosen
 * ids and the automation workflow turns them into image, music and subtitle hints.
 */
public final class JourneyCatalog {

  private JourneyCatalog() {}

  public record Niche(String id, String name, String description, String tone, String audience) {}

  public record Language(String code, String label, String flag, String speech) {}

  public record Voice(String id, String name, String gender, String style) {}

  public record MusicPreset(String id, String name, String description) {}

  public record ArtStyle(String id, String name, String promptHint) {}

  public record CaptionStyle(String id, String name, boolean wordByWord) {}

  public record VisualEffect(String id, String name, String description, String promptHint) {}

  public record Duration(String id, String label, int targetSeconds) {}

  public static final String EFFECT_GLITCH = "GLITCH";
  public static final String EFFECT_ANIMATED_HOOK = "ANIMATED_HOOK";

  private static final List<Niche> NICHES =
      List.of(
          new Niche(
              "scary-stories",
              "Scary stories",
              "Scary stories that give you goosebumps",
              "Calm",
              "Horror and suspense fans"),
          new Niche(
              "history",
              "History",
              "Viral videos about history spanning from ancient times to the modern day.",
              "Documentary",
              "History enthusiasts"),
          new Niche(
              "greek-mythology",
              "Greek Mythology",
              "Shocking and dramatic stories from Greek mythology.",
              "Authoritative",
              "Mythology fans"),
          new Niche(
              "historical-figures",
              "Historical Figures",
              "Life story in one minute videos about the most important historical figures.",
              "Documentary",
              "Curious learners"),
          new Niche(
              "true-crime",
              "True Crime",
              "Viral videos about true crime stories.",
              "Calm",
              "True crime fans"),
          new Niche(
              "stoic-motivation",
              "Stoic Motivation",
              "Viral videos about stoic philosophy and life lessons.",
              "Authoritative",
              "Self-improvement seekers"),
          new Niche(
              "good-morals",
              "Good morals",
              "Viral videos that teach people good morals and life lessons.",
              "Conversational",
              "General audience"),
          new Niche(
              "children-stories",
              "Children stories",
              "Heartwarming animal stories with a lesson, perfect for kids.",
              "Playful",
              "Parents and young children"),
          new Niche(
              "school-gossip",
              "School gossip",
              "Viral school gossip stories and hallway drama, told like you heard it first.",
              "Conversational",
              "Teens and young adults"),
          new Niche(
              "act-of-kindness",
              "Act of kindness",
              "Heartwarming stories of everyday kindness that restore your faith in people.",
              "Warm",
              "General audience"),
          new Niche(
              "biblical-stories",
              "Biblical stories",
              "Dramatic retellings of the most famous stories from the Bible.",
              "Documentary",
              "Faith and history fans"),
          new Niche(
              "anime-stories",
              "Anime stories",
              "Anime-style stories with dramatic twists and larger-than-life characters.",
              "Playful",
              "Anime fans"),
          new Niche(
              "heists",
              "Heists",
              "Real and legendary heist stories — the plan, the crew and the getaway.",
              "Calm",
              "Crime and thriller fans"));

  private static final List<Language> LANGUAGES =
      List.of(
          new Language("en", "English", "🇬🇧", "en-GB"),
          new Language("es", "Spanish", "🇪🇸", "es-ES"),
          new Language("de", "German", "🇩🇪", "de-DE"),
          new Language("fr", "French", "🇫🇷", "fr-FR"),
          new Language("hi", "Hindi", "🇮🇳", "hi-IN"),
          new Language("pt", "Portuguese", "🇵🇹", "pt-PT"),
          new Language("ja", "Japanese", "🇯🇵", "ja-JP"));

  private static final List<Voice> VOICES =
      List.of(
          new Voice("adam", "Adam", "Male", "Confident"),
          new Voice("brittney", "Brittney", "Female", "Energetic"),
          new Voice("jonah", "Jonah", "Male", "Storyteller"),
          new Voice("hope", "Hope", "Female", "Bright"),
          new Voice("jamal", "Jamal", "Male", "Chill"),
          new Voice("zara", "Zara", "Female", "Conversational"),
          new Voice("peter", "Peter", "Male", "Confident"),
          new Voice("jessica", "Jessica", "Female", "Conversational"),
          new Voice("james", "James", "Male", "Husky"),
          new Voice("nora", "Nora", "Female", "Storyteller"),
          new Voice("eli", "Eli", "Male", "Bright"),
          new Voice("maya", "Maya", "Female", "Chill"));

  private static final List<MusicPreset> MUSIC_PRESETS =
      List.of(
          new MusicPreset("creepy-melody", "Creepy melody", "Haunting and unsettling melody"),
          new MusicPreset("horror-piano", "Horror piano", "Dark and chilling piano keys"),
          new MusicPreset(
              "unsolved-mystery", "Unsolved mystery", "Suspenseful and intriguing atmosphere"),
          new MusicPreset(
              "8bit-slowed", "8-bit slowed", "Eerie chiptune with a haunting retro feel"),
          new MusicPreset(
              "quiet-before-storm",
              "Quiet before storm",
              "Building tension and anticipation for dramatic reveals"),
          new MusicPreset("epic-rise", "Epic rise", "Big cinematic swell for dramatic stories"),
          new MusicPreset(
              "soft-piano", "Soft piano", "Gentle emotional piano for heartfelt stories"),
          new MusicPreset(
              "lofi-loop", "Lo-fi loop", "Relaxed beat that stays out of the narration's way"));

  private static final List<ArtStyle> ART_STYLES =
      List.of(
          new ArtStyle(
              "comic",
              "Comic",
              "comic book illustration, bold ink outlines, flat vibrant colours, halftone shading,"
                  + " clearly lit subject, readable on a small screen"),
          new ArtStyle(
              "creepy-comic",
              "Creepy Comic",
              "creepy comic illustration, heavy shadows, desaturated palette, unsettling mood,"
                  + " clearly lit subject, readable on a small screen"),
          new ArtStyle(
              "modern-cartoon",
              "Modern Cartoon",
              "modern cartoon illustration, clean vector shapes, soft shading, clearly lit subject,"
                  + " readable on a small screen"),
          new ArtStyle(
              "disney",
              "Disney",
              "classic animated film style, expressive eyes, soft cinematic lighting, painterly"
                  + " backgrounds"),
          new ArtStyle(
              "mythology",
              "Mythology",
              "epic mythology illustration, heroic figures, marble and gold, dramatic god rays,"
                  + " clearly lit subject, readable on a small screen"),
          new ArtStyle(
              "pixel-art",
              "Pixel Art",
              "16-bit pixel art, crisp pixels, limited palette, retro video game scene, clearly lit"
                  + " subject, readable on a small screen"),
          new ArtStyle(
              "ghibli",
              "Ghibli",
              "hand-painted animated film background, lush nature, soft clouds, warm nostalgic light"),
          new ArtStyle(
              "anime",
              "Anime",
              "modern anime illustration, cel shading, detailed eyes, dynamic composition, clearly"
                  + " lit subject, readable on a small screen"),
          new ArtStyle(
              "painting",
              "Painting",
              "expressive oil painting, visible brush strokes, rich texture, classical composition"),
          new ArtStyle(
              "dark-fantasy",
              "Dark Fantasy",
              "dark fantasy digital painting, ominous atmosphere, glowing embers, gothic detail,"
                  + " clearly lit subject, readable on a small screen"),
          new ArtStyle("lego", "Lego", "LEGO minifigure scene, plastic bricks, studio lighting"),
          new ArtStyle(
              "polaroid",
              "Polaroid",
              "vintage polaroid photograph, soft grain, warm light leaks, instant film look"),
          new ArtStyle(
              "realism",
              "Realism",
              "photorealistic photograph, 50mm lens, natural light, shallow depth of field"),
          new ArtStyle(
              "fantastic",
              "Fantastic",
              "fantastical surreal scene, glowing magical light, vivid colours, dreamlike detail"));

  private static final List<CaptionStyle> CAPTION_STYLES =
      List.of(
          new CaptionStyle("bold-stroke", "Bold Stroke", true),
          new CaptionStyle("red-highlight", "Red Highlight", true),
          new CaptionStyle("sleek", "Sleek", false),
          new CaptionStyle("karaoke", "Karaoke", true),
          new CaptionStyle("majestic", "Majestic", true),
          new CaptionStyle("beast", "Beast", false),
          new CaptionStyle("classic", "Classic", false),
          new CaptionStyle("minimal", "Minimal", false),
          new CaptionStyle("shadow-pop", "Shadow Pop", true),
          new CaptionStyle("elegant", "Elegant", true),
          new CaptionStyle("pixel", "Pixel", true),
          new CaptionStyle("clarity", "Clarity", true));

  private static final List<VisualEffect> VISUAL_EFFECTS =
      List.of(
          new VisualEffect(
              EFFECT_GLITCH,
              "Glitch effect",
              "Glitches the subject with chromatic distortion and eerie shake — perfect for horror,"
                  + " thrillers, and scary content.",
              // Applied by the renderer on one or two short moments instead of being baked into
              // every image prompt: asking the image model for glitches produced red/cyan fringing
              // and unreadable frames that stayed for the whole shot.
              ""),
          new VisualEffect(
              EFFECT_ANIMATED_HOOK,
              "Animated hook",
              "Generate a 5-second motion video for the first scene to hook viewers instantly.",
              ""));

  private static final List<Duration> DURATIONS =
      List.of(
          new Duration("30-40", "30–40 seconds", 40),
          new Duration("40-60", "40–60 seconds", 60),
          new Duration("60-90", "60–90 seconds", 90),
          new Duration("90-120", "90–120 seconds", 120));

  public static List<Niche> niches() {
    return NICHES;
  }

  public static List<Language> languages() {
    return LANGUAGES;
  }

  public static List<Voice> voices() {
    return VOICES;
  }

  public static List<MusicPreset> musicPresets() {
    return MUSIC_PRESETS;
  }

  public static List<ArtStyle> artStyles() {
    return ART_STYLES;
  }

  public static List<CaptionStyle> captionStyles() {
    return CAPTION_STYLES;
  }

  public static List<VisualEffect> visualEffects() {
    return VISUAL_EFFECTS;
  }

  public static List<Duration> durations() {
    return DURATIONS;
  }

  public static Optional<Niche> niche(String id) {
    return findById(NICHES, Niche::id, id);
  }

  public static Optional<Voice> voice(String id) {
    return findById(VOICES, Voice::id, id);
  }

  public static Optional<MusicPreset> musicPreset(String id) {
    return findById(MUSIC_PRESETS, MusicPreset::id, id);
  }

  public static Optional<ArtStyle> artStyle(String id) {
    return findById(ART_STYLES, ArtStyle::id, id);
  }

  /** Art style preset by display name (how a series stores {@code visualStyle}) or by id. */
  public static Optional<ArtStyle> artStyleByNameOrId(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    String wanted = value.trim();
    return ART_STYLES.stream()
        .filter(
            style -> style.name().equalsIgnoreCase(wanted) || style.id().equalsIgnoreCase(wanted))
        .findFirst();
  }

  public static Optional<CaptionStyle> captionStyle(String id) {
    return findById(CAPTION_STYLES, CaptionStyle::id, id);
  }

  public static Optional<VisualEffect> visualEffect(String id) {
    return findById(VISUAL_EFFECTS, VisualEffect::id, id);
  }

  /** Canonical music preset ids for the given input (unknown ids are rejected). */
  public static List<String> knownMusicPresets(List<String> ids, String field) {
    return canonicalIds(ids, field, JourneyCatalog::canonicalMusicPreset);
  }

  /** Canonical visual effect ids for the given input (unknown ids are rejected). */
  public static List<String> knownVisualEffects(List<String> ids, String field) {
    return canonicalIds(ids, field, JourneyCatalog::canonicalVisualEffect);
  }

  /** Canonical caption style id, or an empty string when no style was chosen. */
  public static String knownCaptionStyle(String id) {
    if (id == null || id.isBlank()) {
      return "";
    }
    return canonicalCaptionStyle(id)
        .orElseThrow(
            () -> new IllegalArgumentException("captionStyle is not a known caption style"));
  }

  public static Optional<String> canonicalMusicPreset(String id) {
    return canonicalId(MUSIC_PRESETS, MusicPreset::id, id);
  }

  public static Optional<String> canonicalVisualEffect(String id) {
    return canonicalId(VISUAL_EFFECTS, VisualEffect::id, id);
  }

  public static Optional<String> canonicalCaptionStyle(String id) {
    return canonicalId(CAPTION_STYLES, CaptionStyle::id, id);
  }

  /** True when the series asked for the animated hook (first scene becomes a motion clip). */
  public static boolean animatedHook(List<String> effectIds) {
    return effectIds != null && effectIds.stream().anyMatch(EFFECT_ANIMATED_HOOK::equalsIgnoreCase);
  }

  /**
   * Image/clip prompt style hint for a series: the art style prompt when the style is a known
   * preset, plus every effect hint (for example the glitch effect description).
   */
  public static String styleHint(String visualStyle, List<String> effectIds) {
    String base = visualStyle == null ? "" : visualStyle.trim();
    Optional<ArtStyle> style = artStyleByNameOrId(base);
    if (style.isPresent() && !style.get().promptHint().isBlank()) {
      base = style.get().promptHint();
    }
    List<String> hints = new ArrayList<>();
    if (effectIds != null) {
      for (String id : effectIds) {
        visualEffect(id)
            .map(VisualEffect::promptHint)
            .filter(hint -> !hint.isBlank())
            .ifPresent(hints::add);
      }
    }
    if (hints.isEmpty()) {
      return base;
    }
    String effects = String.join(", ", hints);
    return base.isBlank() ? effects : base + ", " + effects;
  }

  /**
   * Background-music prompt for a series: the selected presets are spelled out so the music model
   * writes a bed that fits the chosen moods, and a series without presets keeps the plain prompt.
   */
  public static String musicPrompt(String title, List<String> presetIds) {
    String base =
        "Background music bed for a short-form social video: "
            + (title == null ? "" : title.trim());
    if (presetIds == null || presetIds.isEmpty()) {
      return base;
    }
    List<String> described = new ArrayList<>();
    for (String id : presetIds) {
      musicPreset(id)
          .ifPresent(preset -> described.add(preset.name() + " (" + preset.description() + ")"));
    }
    if (described.isEmpty()) {
      return base;
    }
    return base + " | music presets: " + String.join(" or ", described);
  }

  /** Short sample sentence per ISO language code, used for voice previews. */
  private static final java.util.Map<String, String> VOICE_SAMPLE_LINES =
      java.util.Map.of(
          "en", "Hi, I'm %s. This is how your narration will sound.",
          "es", "Hola, soy %s. Así sonará tu narración.",
          "de", "Hallo, ich bin %s. So klingt deine Erzählung.",
          "fr", "Bonjour, je suis %s. Voici comment sonnera votre narration.",
          "hi", "नमस्ते, मैं %s हूँ। आपकी कहानी ऐसी सुनाई देगी।",
          "pt", "Olá, sou %s. Assim soará a sua narração.",
          "ja", "こんにちは、%sです。ナレーションはこのように聞こえます。");

  /**
   * Sample sentence a voice preview speaks: the studio voice's name, in the chosen language. Used
   * for the provider-generated preview (real voice id + language) and by the demo transport.
   */
  public static String voiceSampleLine(String voiceId, String language) {
    String name = voice(voiceId).map(Voice::name).orElse("your studio voice");
    String template =
        SpeechVoiceCatalog.languageCode(language).map(VOICE_SAMPLE_LINES::get).orElse(null);
    return String.format(template == null ? VOICE_SAMPLE_LINES.get("en") : template, name);
  }

  private static <T> Optional<T> findById(List<T> values, Function<T, String> id, String wanted) {
    return canonicalId(values, id, wanted)
        .flatMap(
            canonical -> values.stream().filter(v -> id.apply(v).equals(canonical)).findFirst());
  }

  private static <T> Optional<String> canonicalId(
      List<T> values, Function<T, String> id, String wanted) {
    if (wanted == null || wanted.isBlank()) {
      return Optional.empty();
    }
    String needle = wanted.trim();
    return values.stream()
        .map(id)
        .filter(candidate -> candidate.equalsIgnoreCase(needle))
        .findFirst();
  }

  private static List<String> canonicalIds(
      List<String> ids, String field, Function<String, Optional<String>> canonical) {
    if (ids == null || ids.isEmpty()) {
      return List.of();
    }
    Set<String> result = new LinkedHashSet<>();
    for (String id : ids) {
      if (id == null || id.isBlank()) {
        continue;
      }
      String resolved =
          canonical
              .apply(id)
              .orElseThrow(() ->
                  new IllegalArgumentException(
                      field + " contains an unknown preset: " + id.trim()));
      result.add(resolved);
    }
    if (result.size() > 12) {
      throw new IllegalArgumentException(field + " cannot contain more than 12 presets");
    }
    return List.copyOf(result);
  }
}
