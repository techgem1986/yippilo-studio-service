package com.yippilo.studio.application.content;

import com.yippilo.studio.domain.content.PromptKind;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Built-in prompt templates seeded per user (FR-CONT-011). Each template documents the exact
 * line-oriented output format that {@link TopicIdeaParser}, {@link ScriptTextAnalyzer} and {@link
 * PlatformMetadataParser} understand, so model output can be parsed deterministically.
 */
public final class BuiltinPrompts {

  public static final String TOPIC_KEY = "topic_ideas";
  public static final String SCRIPT_KEY = "script_generation";
  public static final String REWRITE_KEY = "script_rewrite";
  public static final String HOOK_KEY = "script_hook";
  public static final String METADATA_KEY = "platform_metadata";

  private BuiltinPrompts() {}

  /** A built-in prompt template definition with its system prompt and output token budget. */
  public record Builtin(
      String templateKey,
      PromptKind kind,
      String content,
      String systemPrompt,
      int maxOutputTokens) {}

  /**
   * The script template as it shipped before the {@code NOT:} (negative action) line and the
   * no-lettering rule were added. Kept verbatim so an *unmodified* seeded template can be moved to
   * the current built-in while a creator's edited version is left alone (REQ-VQ-11).
   */
  private static final String SCRIPT_V1 =
      """
      Write a {{durationSeconds}}-second narrated short-form video script for the topic below.

      Series: {{seriesName}}
      Niche: {{nicheName}}
      Language: {{language}}
      Tone: {{tone}}
      Audience: {{audience}}
      Visual style: {{visualStyle}}
      Topic: {{topicTitle}}
      Angle: {{topicAngle}}

      Output format (follow it exactly):
      [HOOK]
      one sentence of ten words or fewer that stops the scroll.

      [BIBLE]
      one line fixing the recurring characters (age, hair, clothing), the setting and the colour palette.

      [SHOT 1]
      SAY: the words spoken over this shot (twelve words or fewer, one idea).
      SHOW: what the picture must show — subject, action and camera (wide / close-up / detail).

      [SHOT 2]
      ...continue with one [SHOT n] block per picture; aim for 2.5 to 5 seconds per shot (about 10 to 14 shots for 40 seconds, 15 to 20 for 60 seconds). The first shot carries the most striking image.

      The last [SHOT n] is the ending: SAY is a short call to action, or one line that loops back to the hook, and SHOW is a fresh closing image.

      [CTA]
      repeat the call to action above as a single line of ten words or fewer (or leave the section out when the last shot loops back to the hook).

      Rules: write only the script text. Say what is actually true; never present a later retelling as ancient history or fact. No on-screen text. Keep the narration within about {{wordBudget}} words so it fits {{durationSeconds}} seconds. Hard limits, count the words: [HOOK] ten or fewer, [CTA] ten or fewer, every SAY line twelve or fewer — a longer line makes one picture sit on screen for too long. SHOW lines go straight to an image model that blocks violent, gory, weapon and adult wording: describe the moment with subject, mood, light and camera instead of blood, injuries, weapons or nudity.
      """;

  /**
   * Built-in contents that shipped before the current one, per template key (newest first). Used to
   * tell an *unmodified* seeded template from one the creator edited: only the former may be moved
   * to the current built-in (REQ-VQ-11 — never overwrite a custom prompt).
   */
  private static final Map<String, List<String>> PREVIOUS_CONTENTS =
      Map.of(SCRIPT_KEY, List.of(SCRIPT_V1));

  /**
   * Previous built-in contents for a template key, newest first; empty when there is no history.
   */
  public static List<String> previousContents(String templateKey) {
    return PREVIOUS_CONTENTS.getOrDefault(templateKey, List.of());
  }

  /** Whitespace-insensitive comparison key for built-in template content. */
  public static String normalise(String content) {
    return content == null ? "" : content.strip().replaceAll("\\s+", " ");
  }

  public static List<Builtin> all() {
    return List.of(topic(), script(), rewrite(), hook(), metadata());
  }

  public static Optional<Builtin> byKey(String templateKey) {
    return all().stream().filter(item -> item.templateKey().equals(templateKey)).findFirst();
  }

  public static Builtin topic() {
    return new Builtin(
        TOPIC_KEY,
        PromptKind.TOPIC,
        """
        Generate {{count}} short-form video topic ideas for the content series below.

        Series: {{seriesName}}
        Niche: {{nicheName}}
        Language: {{language}}
        Tone: {{tone}}
        Audience: {{audience}}
        Target duration: {{durationSeconds}} seconds
        Visual style: {{visualStyle}}

        Respond with one idea per line in the form: TITLE | ANGLE | SCORE
        SCORE is an integer from 0 to 100 estimating audience fit. Do not add headings, numbering or extra commentary.
        """,
        "You are a short-form video content strategist. Follow the requested output format exactly.",
        800);
  }

  public static Builtin script() {
    return new Builtin(
        SCRIPT_KEY,
        PromptKind.SCRIPT,
        """
        Write a {{durationSeconds}}-second narrated short-form video script for the topic below.

        Series: {{seriesName}}
        Niche: {{nicheName}}
        Language: {{language}}
        Tone: {{tone}}
        Audience: {{audience}}
        Visual style: {{visualStyle}}
        Topic: {{topicTitle}}
        Angle: {{topicAngle}}

        Output format (follow it exactly):
        [HOOK]
        one sentence of ten words or fewer that stops the scroll.

        [BIBLE]
        one line fixing the recurring characters (age, hair, clothing), the setting and the colour palette.

        [SHOT 1]
        SAY: the words spoken over this shot (twelve words or fewer, one idea).
        SHOW: what the picture must show — subject, action and camera (wide / close-up / detail).
        NOT: (optional) anything the picture must not show, for example fire, smoke or lettering.

        [SHOT 2]
        ...continue with one [SHOT n] block per picture; aim for 2.5 to 5 seconds per shot (about 10 to 14 shots for 40 seconds, 15 to 20 for 60 seconds). The first shot carries the most striking image.

        The last [SHOT n] is the ending: SAY is a short call to action, or one line that loops back to the hook, and SHOW is a fresh closing image.

        [CTA]
        repeat the call to action above as a single line of ten words or fewer (or leave the section out when the last shot loops back to the hook).

        Rules: write only the script text. Say what is actually true; never present a later retelling as ancient history or fact. No on-screen text and never ask a SHOW line for lettering, logos, captions or signs — the picture is generated without text. Keep the narration within about {{wordBudget}} words so it fits {{durationSeconds}} seconds. Hard limits, count the words: [HOOK] ten or fewer, [CTA] ten or fewer, every SAY line twelve or fewer — a longer line makes one picture sit on screen for too long. SHOW lines go straight to an image model that blocks violent, gory, weapon and adult wording: describe the moment with subject, mood, light and camera instead of blood, injuries, weapons or nudity.
        """,
        "You are a short-form video scriptwriter. Follow the requested output format exactly.",
        2400);
  }

  public static Builtin rewrite() {
    return new Builtin(
        REWRITE_KEY,
        PromptKind.REWRITE,
        """
        Rewrite the script below to be clearer and more engaging while preserving the [HOOK], [BIBLE], [SHOT n] (SAY:/SHOW:), [SCENE n] and [CTA] structure.

        Series: {{seriesName}}
        Language: {{language}}
        Tone: {{tone}}
        Audience: {{audience}}
        Target duration: {{durationSeconds}} seconds

        Script:
        {{scriptBody}}

        Rewrite the script below as instructed above and return only the rewritten script starting with [HOOK].
        """,
        "You are a short-form video script editor. Follow the requested output format exactly.",
        2400);
  }

  public static Builtin hook() {
    return new Builtin(
        HOOK_KEY,
        PromptKind.HOOK,
        """
        Write one alternative opening hook (one sentence of twelve words or fewer) for this script.
        Keep it in {{language}} and match a {{tone}} tone for {{audience}}.

        Script:
        {{scriptBody}}

        Write one alternative opening hook and return only that sentence.
        """,
        "You are a short-form video script editor. Return only the requested sentence.",
        200);
  }

  public static Builtin metadata() {
    return new Builtin(
        METADATA_KEY,
        PromptKind.METADATA,
        """
        Generate platform-specific publishing metadata for this script. Use {{language}} and keep a {{tone}} tone for {{audience}}.

        Series: {{seriesName}}
        Topic: {{topicTitle}}
        Script:
        {{scriptBody}}

        Respond in exactly this format, with one field per line:
        [YOUTUBE]
        title: ...
        description: ...
        tags: tag one, tag two
        [FACEBOOK]
        title: ...
        description: ...
        [INSTAGRAM]
        caption: ...
        hashtags: #tag1 #tag2
        """,
        "You are a social media publishing assistant. Follow the requested output format exactly.",
        800);
  }
}
