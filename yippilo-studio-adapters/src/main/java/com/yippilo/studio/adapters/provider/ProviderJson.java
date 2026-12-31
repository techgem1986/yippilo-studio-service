package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** JSON helpers for provider adapters (Jackson 3 {@code tools.jackson} namespace). */
final class ProviderJson {

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private ProviderJson() {}

  static JsonNode parse(String body) {
    if (body == null || body.isBlank()) {
      return MAPPER.createObjectNode();
    }
    try {
      return MAPPER.readTree(body);
    } catch (RuntimeException exception) {
      throw new ProviderCallException(
          ProviderFailureType.UNKNOWN, false, "Provider returned a malformed JSON response.");
    }
  }

  static String write(Object value) {
    return MAPPER.writeValueAsString(value);
  }

  static JsonNode node(JsonNode parent, String field) {
    if (parent == null) {
      return null;
    }
    JsonNode child = parent.get(field);
    return child == null || child.isNull() ? null : child;
  }

  static String text(JsonNode parent, String field) {
    JsonNode child = node(parent, field);
    return child == null ? null : child.asText();
  }

  static Integer integer(JsonNode parent, String field) {
    JsonNode child = node(parent, field);
    if (child == null || !child.isNumber()) {
      return null;
    }
    return child.asInt();
  }

  static Long longValue(JsonNode parent, String field) {
    JsonNode child = node(parent, field);
    if (child == null || !child.isNumber()) {
      return null;
    }
    return child.asLong();
  }

  static BigDecimal decimal(JsonNode parent, String field) {
    JsonNode child = node(parent, field);
    if (child == null || !child.isNumber() && !child.isTextual()) {
      return null;
    }
    try {
      return new BigDecimal(child.asText().trim());
    } catch (NumberFormatException exception) {
      return null;
    }
  }

  static Double number(JsonNode parent, String field) {
    BigDecimal value = decimal(parent, field);
    return value == null ? null : value.doubleValue();
  }

  static JsonNode first(JsonNode arrayNode) {
    if (arrayNode == null || !arrayNode.isArray() || arrayNode.isEmpty()) {
      return null;
    }
    return arrayNode.get(0);
  }

  static Map<String, String> bearer(String apiKey) {
    return Map.of("Accept", "application/json", "Authorization", "Bearer " + apiKey);
  }

  static String urlEncode(String value) {
    return java.net.URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8)
        .replace("+", "%20");
  }
}
