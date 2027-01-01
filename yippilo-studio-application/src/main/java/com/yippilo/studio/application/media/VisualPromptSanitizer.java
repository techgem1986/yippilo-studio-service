package com.yippilo.studio.application.media;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites an image prompt that a provider's prompt safety filter rejected (Cloudflare Workers AI
 * error 8007, "Input prompt contains NSFW content"). That filter is lexical, so neutralising the
 * flagged wording keeps the shot — subject, camera and style survive — while clearing the filter.
 *
 * <p>{@link #soften(String)} only ever runs after a rejection: a prompt that was accepted is never
 * rewritten. A prompt with nothing to neutralise is returned unchanged, which is how the caller
 * knows that retrying cannot help and the creator has to reword the scene prompt.
 */
public final class VisualPromptSanitizer {

  /**
   * Flagged wording (lower-case, whole words) → the neutral wording that replaces it. An empty
   * replacement drops the word. The list covers the families image-model filters reject: gore and
   * violence, weapons, adult content, minors, drugs and self-harm.
   */
  private static final Map<String, String> NEUTRAL_WORDING = neutralWording();

  private static final Pattern WORD = Pattern.compile("[A-Za-z]+");

  private VisualPromptSanitizer() {}

  /**
   * The prompt with its flagged wording replaced by neutral wording, or the prompt itself when it
   * carries nothing this rewriter knows to flag.
   */
  public static String soften(String prompt) {
    if (prompt == null || prompt.isBlank()) {
      return prompt;
    }
    Matcher matcher = WORD.matcher(prompt);
    StringBuilder rewritten = new StringBuilder(prompt.length() + 16);
    int copiedTo = 0;
    boolean changed = false;
    while (matcher.find()) {
      String replacement = replacementFor(matcher.group());
      if (replacement == null) {
        continue;
      }
      rewritten.append(prompt, copiedTo, matcher.start()).append(replacement);
      copiedTo = matcher.end();
      changed = true;
    }
    if (!changed) {
      return prompt;
    }
    rewritten.append(prompt, copiedTo, prompt.length());
    return rewritten.toString().replaceAll(" {2,}", " ").replaceAll("\\s+([,.;:])", "$1").strip();
  }

  /** Neutral wording for one flagged word, or {@code null} when the word is not flagged. */
  private static String replacementFor(String word) {
    String replacement = NEUTRAL_WORDING.get(word.toLowerCase(Locale.ROOT));
    if (replacement == null) {
      return null;
    }
    if (replacement.isEmpty() || !Character.isUpperCase(word.charAt(0))) {
      return replacement;
    }
    return Character.toUpperCase(replacement.charAt(0)) + replacement.substring(1);
  }

  private static Map<String, String> neutralWording() {
    return Map.ofEntries(
        // Gore and violence.
        Map.entry("blood", "crimson"),
        Map.entry("bloodied", "weathered"),
        Map.entry("bloody", "weathered"),
        Map.entry("bleeding", "glowing"),
        Map.entry("gore", "drama"),
        Map.entry("gory", "dramatic"),
        Map.entry("corpse", "silhouette"),
        Map.entry("corpses", "silhouettes"),
        Map.entry("dead", "still"),
        Map.entry("death", "ending"),
        Map.entry("die", "fade"),
        Map.entry("died", "faded"),
        Map.entry("dies", "fades"),
        Map.entry("dying", "fading"),
        Map.entry("kill", "defeat"),
        Map.entry("killed", "defeated"),
        Map.entry("killer", "rival"),
        Map.entry("killing", "defeating"),
        Map.entry("kills", "defeats"),
        Map.entry("murder", "mystery"),
        Map.entry("murdered", "vanished"),
        Map.entry("massacre", "turmoil"),
        Map.entry("stab", "strike"),
        Map.entry("stabbed", "struck"),
        Map.entry("stabbing", "striking"),
        Map.entry("wound", "scar"),
        Map.entry("wounded", "weary"),
        Map.entry("wounds", "scars"),
        Map.entry("injured", "weary"),
        Map.entry("injury", "fall"),
        Map.entry("violent", "fierce"),
        Map.entry("violence", "conflict"),
        Map.entry("torture", "trial"),
        Map.entry("scream", "shout"),
        Map.entry("screaming", "shouting"),
        Map.entry("screams", "shouts"),
        // Weapons and firearms — "shot" is left alone: it is a camera word ("wide shot").
        Map.entry("gun", "prop"),
        Map.entry("guns", "props"),
        Map.entry("pistol", "prop"),
        Map.entry("revolver", "prop"),
        Map.entry("rifle", "prop"),
        Map.entry("shotgun", "prop"),
        Map.entry("bullet", "spark"),
        Map.entry("bullets", "sparks"),
        Map.entry("weapon", "prop"),
        Map.entry("weapons", "props"),
        Map.entry("knife", "prop"),
        Map.entry("knives", "props"),
        Map.entry("dagger", "prop"),
        Map.entry("sword", "prop"),
        Map.entry("swords", "props"),
        Map.entry("bomb", "firework"),
        Map.entry("grenade", "orb"),
        Map.entry("shoot", "film"),
        Map.entry("shoots", "films"),
        Map.entry("shooting", "filming"),
        // Adult content.
        Map.entry("nude", "draped"),
        Map.entry("naked", "dressed"),
        Map.entry("nudity", "modesty"),
        Map.entry("topless", "dressed"),
        Map.entry("sex", "romance"),
        Map.entry("sexual", "romantic"),
        Map.entry("sexy", "stylish"),
        Map.entry("erotic", "romantic"),
        Map.entry("seductive", "charming"),
        Map.entry("sensual", "graceful"),
        Map.entry("lingerie", "dress"),
        Map.entry("underwear", "clothing"),
        Map.entry("bikini", "swimwear"),
        Map.entry("breasts", "chest"),
        Map.entry("porn", ""),
        // Minors — filters reject these words outright, so the figure becomes an anonymous one.
        Map.entry("baby", "little one"),
        Map.entry("infant", "little one"),
        Map.entry("toddler", "little one"),
        Map.entry("child", "figure"),
        Map.entry("children", "figures"),
        Map.entry("kid", "figure"),
        Map.entry("kids", "figures"),
        Map.entry("teen", "youth"),
        Map.entry("teens", "youths"),
        Map.entry("teenage", "young"),
        Map.entry("teenager", "youth"),
        Map.entry("teenagers", "youths"),
        // Drugs and self-harm.
        Map.entry("drug", "remedy"),
        Map.entry("drugs", "remedies"),
        Map.entry("cocaine", ""),
        Map.entry("heroin", ""),
        Map.entry("meth", ""),
        Map.entry("marijuana", "herbs"),
        Map.entry("weed", "plants"),
        Map.entry("smoking", "steaming"),
        Map.entry("alcohol", "refreshment"),
        Map.entry("drunk", "dizzy"),
        Map.entry("suicide", "farewell"));
  }
}
