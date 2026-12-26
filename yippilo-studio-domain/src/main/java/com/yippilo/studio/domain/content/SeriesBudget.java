package com.yippilo.studio.domain.content;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Series-level daily/monthly budget display configuration stored as JSONB (FR-CONT-005,
 * FR-BILL-007). Enforcement itself lives in the provider spend-admission gate; these values drive
 * UI hints.
 */
public record SeriesBudget(BigDecimal dailyLimit, BigDecimal monthlyLimit, String currency) {

  public SeriesBudget {
    dailyLimit = dailyLimit == null ? BigDecimal.ZERO : dailyLimit;
    monthlyLimit = monthlyLimit == null ? BigDecimal.ZERO : monthlyLimit;
    if (dailyLimit.signum() < 0 || monthlyLimit.signum() < 0) {
      throw new IllegalArgumentException("budget limits must be >= 0");
    }
    currency =
        currency == null || currency.isBlank() ? "USD" : currency.trim().toUpperCase(Locale.ROOT);
    if (!currency.matches("[A-Z]{3}")) {
      throw new IllegalArgumentException("budget.currency must be a 3-letter ISO code");
    }
  }

  public static SeriesBudget defaultBudget() {
    return new SeriesBudget(BigDecimal.ZERO, BigDecimal.ZERO, "USD");
  }

  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("dailyLimit", dailyLimit);
    map.put("monthlyLimit", monthlyLimit);
    map.put("currency", currency);
    return map;
  }

  public static SeriesBudget fromMap(Map<String, Object> raw) {
    if (raw == null || raw.isEmpty()) {
      return defaultBudget();
    }
    return new SeriesBudget(
        parseAmount(raw.get("dailyLimit"), "budget.dailyLimit"),
        parseAmount(raw.get("monthlyLimit"), "budget.monthlyLimit"),
        raw.get("currency") == null ? "USD" : raw.get("currency").toString());
  }

  private static BigDecimal parseAmount(Object value, String field) {
    if (value == null || value.toString().isBlank()) {
      return BigDecimal.ZERO;
    }
    if (value instanceof BigDecimal decimal) {
      return decimal;
    }
    if (value instanceof Number number) {
      return new BigDecimal(number.toString());
    }
    try {
      return new BigDecimal(value.toString().trim());
    } catch (NumberFormatException exception) {
      throw new IllegalArgumentException(field + " must be a number");
    }
  }
}
