package com.yippilo.studio.domain.provider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.Optional;

/**
 * Computes estimated generation cost from a model's pricing metadata snapshot (FR-BILL-004/006).
 *
 * <p>Pricing key contract (USD unless {@code currency} is present):
 *
 * <ul>
 *   <li>{@code inputPer1k} / {@code outputPer1k} — price per 1,000 input/output tokens;
 *   <li>{@code perImage} — price per generated image;
 *   <li>{@code perSecond} — price per second of video;
 *   <li>{@code per1kChars} — price per 1,000 characters of speech;
 *   <li>{@code perMinute} — price per minute of transcription/music.
 * </ul>
 *
 * An absent required key yields {@link Optional#empty()}: the estimate is unknown, never invented.
 */
public final class CostCalculator {

  public static final String DEFAULT_CURRENCY = "USD";

  private CostCalculator() {}

  public static Optional<BigDecimal> estimateText(
      Map<String, Object> pricing, long inputTokens, long outputTokens) {
    Optional<BigDecimal> input = decimal(pricing, "inputPer1k");
    Optional<BigDecimal> output = decimal(pricing, "outputPer1k");
    if (input.isEmpty() && output.isEmpty()) {
      return Optional.empty();
    }
    BigDecimal cost =
        input
            .orElse(BigDecimal.ZERO)
            .multiply(BigDecimal.valueOf(Math.max(0, inputTokens)))
            .divide(BigDecimal.valueOf(1000), 8, RoundingMode.HALF_UP)
            .add(
                output
                    .orElse(BigDecimal.ZERO)
                    .multiply(BigDecimal.valueOf(Math.max(0, outputTokens)))
                    .divide(BigDecimal.valueOf(1000), 8, RoundingMode.HALF_UP));
    return Optional.of(normalize(cost));
  }

  public static Optional<BigDecimal> estimateImage(Map<String, Object> pricing, int images) {
    return decimal(pricing, "perImage")
        .map(unit -> normalize(unit.multiply(BigDecimal.valueOf(Math.max(0, images)))));
  }

  public static Optional<BigDecimal> estimateVideo(Map<String, Object> pricing, int seconds) {
    return decimal(pricing, "perSecond")
        .map(unit -> normalize(unit.multiply(BigDecimal.valueOf(Math.max(0, seconds)))));
  }

  public static Optional<BigDecimal> estimateSpeech(Map<String, Object> pricing, long characters) {
    return decimal(pricing, "per1kChars")
        .map(unit ->
            normalize(
                unit.multiply(BigDecimal.valueOf(Math.max(0, characters)))
                    .divide(BigDecimal.valueOf(1000), 8, RoundingMode.HALF_UP)));
  }

  public static Optional<BigDecimal> estimateMinutes(
      Map<String, Object> pricing, BigDecimal minutes) {
    return decimal(pricing, "perMinute")
        .map(unit ->
            normalize(
                unit.multiply(minutes == null ? BigDecimal.ZERO : minutes.max(BigDecimal.ZERO))));
  }

  public static String currencyOf(Map<String, Object> pricing) {
    if (pricing != null && pricing.get("currency") instanceof String value) {
      String trimmed = value.trim().toUpperCase(java.util.Locale.ROOT);
      if (trimmed.matches("[A-Z]{3}")) {
        return trimmed;
      }
    }
    return DEFAULT_CURRENCY;
  }

  private static Optional<BigDecimal> decimal(Map<String, Object> pricing, String key) {
    if (pricing == null) {
      return Optional.empty();
    }
    Object raw = pricing.get(key);
    if (raw == null) {
      return Optional.empty();
    }
    try {
      BigDecimal value =
          raw instanceof BigDecimal decimal ? decimal : new BigDecimal(String.valueOf(raw).trim());
      return value.signum() < 0 ? Optional.empty() : Optional.of(value);
    } catch (NumberFormatException exception) {
      return Optional.empty();
    }
  }

  private static BigDecimal normalize(BigDecimal value) {
    return value.setScale(6, RoundingMode.HALF_UP);
  }
}
