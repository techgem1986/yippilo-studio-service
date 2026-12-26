package com.yippilo.studio.application.content;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces {@code {{placeholder}}} tokens in prompt template content with series/topic context.
 * Unknown placeholders are left untouched so operators can see what a template expects.
 */
public final class PromptRenderer {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");

  private PromptRenderer() {}

  public static String render(String template, Map<String, String> values) {
    if (template == null) {
      return "";
    }
    Map<String, String> safeValues = values == null ? Map.of() : values;
    Matcher matcher = PLACEHOLDER.matcher(template);
    StringBuilder out = new StringBuilder(template.length());
    while (matcher.find()) {
      String key = matcher.group(1);
      String replacement = safeValues.get(key);
      if (replacement == null) {
        matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
      } else {
        matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
      }
    }
    matcher.appendTail(out);
    return out.toString();
  }
}
