package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Minimal outbound HTTP transport for provider adapters. Uses {@link java.net.http.HttpClient} with
 * redirects disabled (preventing redirect-based SSRF bypass), per-call timeouts, and never logs
 * request headers or bodies that may carry credentials.
 */
@Component
public class ProviderHttpTransport {

  private static final Duration MAX_RETRY_AFTER = Duration.ofSeconds(300);

  /**
   * Raw provider response with latency and headers; body may be JSON, binary media or an error
   * payload.
   */
  public record Response(
      int status, String contentType, byte[] body, long latencyMs, Map<String, String> headers) {

    public Response(int status, String contentType, byte[] body, long latencyMs) {
      this(status, contentType, body, latencyMs, Map.of());
    }

    public boolean success() {
      return status >= 200 && status < 300;
    }

    public String text() {
      return body == null ? "" : new String(body, StandardCharsets.UTF_8);
    }

    /** Case-insensitive response header lookup; {@code null} when the header is absent. */
    public String header(String name) {
      if (headers == null || name == null) {
        return null;
      }
      String direct = headers.get(name.toLowerCase(Locale.ROOT));
      if (direct != null) {
        return direct;
      }
      for (Map.Entry<String, String> entry : headers.entrySet()) {
        if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
          return entry.getValue();
        }
      }
      return null;
    }

    /**
     * Parsed {@code Retry-After} header (delta-seconds or HTTP date) telling the client how long to
     * wait before retrying, or {@code null} when the provider sent no usable hint.
     */
    public Duration retryAfter() {
      String value = header("retry-after");
      if (value == null || value.isBlank()) {
        return null;
      }
      String trimmed = value.trim();
      try {
        long seconds = Long.parseLong(trimmed);
        return seconds <= 0 ? Duration.ZERO : capped(Duration.ofSeconds(seconds));
      } catch (NumberFormatException ignored) {
        // Fall through to the HTTP-date form.
      }
      try {
        ZonedDateTime at = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
        Duration delay = Duration.between(ZonedDateTime.now(at.getZone()), at);
        return delay.isNegative() ? Duration.ZERO : capped(delay);
      } catch (DateTimeParseException ignored) {
        return null;
      }
    }

    private static Duration capped(Duration delay) {
      return delay.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : delay;
    }
  }

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

  private final HttpClient client =
      HttpClient.newBuilder()
          .followRedirects(HttpClient.Redirect.NEVER)
          .connectTimeout(CONNECT_TIMEOUT)
          .build();

  public Response get(URI uri, Map<String, String> headers, Duration timeout) {
    return send("GET", uri, headers, null, null, timeout);
  }

  public Response postJson(URI uri, Map<String, String> headers, String json, Duration timeout) {
    return send(
        "POST", uri, headers, json.getBytes(StandardCharsets.UTF_8), "application/json", timeout);
  }

  public Response postBytes(
      URI uri, Map<String, String> headers, byte[] body, String contentType, Duration timeout) {
    return send("POST", uri, headers, body, contentType, timeout);
  }

  private Response send(
      String method,
      URI uri,
      Map<String, String> headers,
      byte[] body,
      String contentType,
      Duration timeout) {
    HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(timeout);
    if (headers != null) {
      headers.forEach(builder::header);
    }
    if (contentType != null) {
      builder.header("Content-Type", contentType);
    }
    if (body != null) {
      builder.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
    } else {
      builder.method(method, HttpRequest.BodyPublishers.noBody());
    }
    long startedNanos = System.nanoTime();
    try {
      HttpResponse<byte[]> response =
          client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
      long latencyMs = (System.nanoTime() - startedNanos) / 1_000_000L;
      String responseContentType = response.headers().firstValue("content-type").orElse("");
      Map<String, String> responseHeaders = new LinkedHashMap<>();
      response
          .headers()
          .map()
          .forEach((name, values) -> {
            if (name != null && values != null && !values.isEmpty()) {
              responseHeaders.put(name.toLowerCase(Locale.ROOT), values.get(0));
            }
          });
      return new Response(
          response.statusCode(),
          responseContentType,
          response.body(),
          latencyMs,
          Map.copyOf(responseHeaders));
    } catch (HttpTimeoutException exception) {
      throw new ProviderCallException(
          ProviderFailureType.TIMEOUT,
          "Provider request timed out after " + timeout.toSeconds() + "s.");
    } catch (IOException exception) {
      throw new ProviderCallException(
          ProviderFailureType.UNAVAILABLE, "Provider could not be reached.");
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderCallException(
          ProviderFailureType.UNAVAILABLE, "Provider request was interrupted.");
    }
  }
}
