package com.yippilo.studio.application.content;

import com.yippilo.studio.domain.content.PromptKind;
import java.util.List;
import java.util.Optional;

/**
 * Built-in prompt templates seeded per workspace (FR-CONT-011). Each template documents the exact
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

        Begin the response with [HOOK] and a single-sentence hook, then break the narration into scenes labelled [SCENE 1], [SCENE 2], ... and finish with [CTA] and one call to action.
        Write only the script text. Target about {{wordBudget}} words of narration.
        """,
        "You are a short-form video scriptwriter. Follow the requested output format exactly.",
        1600);
  }

  public static Builtin rewrite() {
    return new Builtin(
        REWRITE_KEY,
        PromptKind.REWRITE,
        """
        Rewrite the script below to be clearer and more engaging while preserving the [HOOK], [SCENE n] and [CTA] structure.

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
        1600);
  }

  public static Builtin hook() {
    return new Builtin(
        HOOK_KEY,
        PromptKind.HOOK,
        """
        Write one alternative opening hook (one sentence, at most 30 words) for this script.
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
