package com.yippilo.studio.application.content;

import com.yippilo.studio.application.shared.ApplicationException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the line-oriented topic format requested by the topic prompt: {@code TITLE | ANGLE |
 * SCORE}. The parser is tolerant of list numbering, markdown fences and missing angle/score columns
 * (FR-CONT-006).
 */
public final class TopicIdeaParser {

  private static final Pattern LIST_PREFIX = Pattern.compile("^(?:[-*•]|\\d+[.)])\\s+");
  private static final Pattern NUMBER = Pattern.compile("-?\\d+");

  private TopicIdeaParser() {}

  public record TopicIdea(String title, String angle, int score) {}

  public static List<TopicIdea> parse(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }
    List<TopicIdea> ideas = new ArrayList<>();
    for (String rawLine : text.split("\\R")) {
      String line = rawLine.strip();
      if (line.isEmpty() || line.startsWith("```")) {
        continue;
      }
      line = LIST_PREFIX.matcher(line).replaceFirst("").strip();
      if (line.isEmpty()) {
        continue;
      }
      String[] parts = line.split("\\|", -1);
      if (parts.length == 1 && line.endsWith(":")) {
        continue; // preamble such as "Here are your ideas:"
      }
      String title = clean(parts[0]);
      if (title.isEmpty()) {
        continue;
      }
      String angle = parts.length > 1 ? clean(parts[1]) : "";
      int score = 75;
      if (parts.length > 2) {
        Matcher matcher = NUMBER.matcher(parts[2]);
        if (matcher.find()) {
          try {
            score = Math.max(0, Math.min(100, Integer.parseInt(matcher.group())));
          } catch (NumberFormatException ignored) {
            score = 75;
          }
        }
      }
      if (title.length() > 240) {
        title = title.substring(0, 240).strip();
      }
      if (angle.length() > 200) {
        angle = angle.substring(0, 200).strip();
      }
      ideas.add(new TopicIdea(title, angle, score));
    }
    return ideas;
  }

  /** Parses and requires at least one idea, otherwise raises a provider-format error. */
  public static List<TopicIdea> parseOrThrow(String text) {
    List<TopicIdea> ideas = parse(text);
    if (ideas.isEmpty()) {
      throw ApplicationException.providerUnavailable(
          "TOPIC_GENERATION_EMPTY",
          "The model response did not contain any topic ideas in the expected format.");
    }
    return ideas;
  }

  private static String clean(String raw) {
    String value = raw == null ? "" : raw.strip();
    while (value.length() >= 2) {
      char first = value.charAt(0);
      char last = value.charAt(value.length() - 1);
      boolean quoted =
          (first == '"' && last == '"')
              || (first == '\'' && last == '\'')
              || (first == '`' && last == '`')
              || (first == '*' && last == '*');
      if (!quoted) {
        break;
      }
      value = value.substring(1, value.length() - 1).strip();
    }
    return value;
  }

  public static Optional<TopicIdea> find(List<TopicIdea> ideas, String title) {
    String normalized = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
    return ideas.stream()
        .filter(idea -> idea.title().toLowerCase(Locale.ROOT).equals(normalized))
        .findFirst();
  }
}
