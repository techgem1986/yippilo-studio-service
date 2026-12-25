package com.yippilo.studio.api.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpHeaders;

/**
 * Writes RFC 9457-style problem documents for cases that bypass {@code @RestControllerAdvice}
 * (Spring Security entry points and denied handlers).
 */
public final class ProblemResponseWriter {

  public static final String PROBLEM_JSON = "application/problem+json";
  public static final String REQUEST_ID_ATTRIBUTE = "yippilo.requestId";

  private ProblemResponseWriter() {}

  public static void write(
      HttpServletRequest request,
      HttpServletResponse response,
      int status,
      String code,
      String title,
      String detail)
      throws IOException {
    response.setStatus(status);
    response.setHeader(HttpHeaders.CONTENT_TYPE, PROBLEM_JSON);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());

    String requestId = requestId(request);
    String body =
        "{"
            + "\"type\":\""
            + escape("https://yippilo.local/problems/" + code.toLowerCase(Locale.ROOT))
            + "\","
            + "\"title\":\""
            + escape(title)
            + "\","
            + "\"status\":"
            + status
            + ","
            + "\"detail\":\""
            + escape(detail)
            + "\","
            + "\"instance\":\""
            + escape(request.getRequestURI())
            + "\","
            + "\"code\":\""
            + escape(code)
            + "\","
            + "\"requestId\":\""
            + escape(requestId)
            + "\"}";
    response.getWriter().write(body);
  }

  public static String requestId(HttpServletRequest request) {
    Object value = request.getAttribute(REQUEST_ID_ATTRIBUTE);
    return value == null ? "" : value.toString();
  }

  private static String escape(String raw) {
    if (raw == null) {
      return "";
    }
    StringBuilder out = new StringBuilder(raw.length() + 8);
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    return out.toString();
  }
}
