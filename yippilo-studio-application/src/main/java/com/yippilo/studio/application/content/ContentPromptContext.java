package com.yippilo.studio.application.content;

import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.jobs.BackgroundJob;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared prompt variables and provider idempotency keys for content generation use cases. */
final class ContentPromptContext {

  private ContentPromptContext() {}

  static Map<String, String> seriesValues(ContentSeries series) {
    Map<String, String> values = new LinkedHashMap<>();
    values.put("seriesName", series.name());
    values.put("nicheName", series.nicheName());
    values.put("language", series.language());
    values.put("tone", series.tone());
    values.put("audience", series.audience());
    values.put("durationSeconds", String.valueOf(series.targetDurationSeconds()));
    values.put("visualStyle", series.visualStyle());
    values.put("wordBudget", String.valueOf(Math.round(series.targetDurationSeconds() * 2.5)));
    return values;
  }

  static Map<String, String> topicValues(
      ContentSeries series, String topicTitle, String topicAngle) {
    Map<String, String> values = seriesValues(series);
    values.put("topicTitle", topicTitle == null ? "" : topicTitle);
    values.put("topicAngle", topicAngle == null ? "" : topicAngle);
    return values;
  }

  static Map<String, String> scriptValues(ContentSeries series, String scriptBody) {
    Map<String, String> values = seriesValues(series);
    values.put("scriptBody", scriptBody == null ? "" : scriptBody);
    return values;
  }

  /**
   * Provider idempotency key for one job attempt. A retry of a failed job is a new attempt and must
   * not reuse the released reservation key, so the attempt number is part of the key.
   */
  static String providerIdempotencyKey(BackgroundJob job) {
    return "job-" + job.id() + "-a" + job.attempts();
  }
}
