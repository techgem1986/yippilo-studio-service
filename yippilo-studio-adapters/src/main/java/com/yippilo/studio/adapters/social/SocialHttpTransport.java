package com.yippilo.studio.adapters.social;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Minimal outbound HTTP transport for social OAuth/publishing adapters: redirects disabled (no
 * redirect-based SSRF bypass), per-call timeout, bounded response handling, and no logging of
 * headers or bodies that may carry tokens. Used by OAuth providers, publishing adapters and the
 * media-delivery reachability probe.
 */
public class SocialHttpTransport {

  /** Raw response with latency; body may be JSON, binary or empty. */
  public record Response(
      int status,
      String contentType,
      byte[] body,
      long latencyMs,
      Map<String, java.util.List<String>> headers) {
    public boolean success() {
      return status >= 200 && status < 300;
    }

    public String text() {
      return body == null ? "" : new String(body, StandardCharsets.UTF_8);
    }

    public String firstHeader(String name) {
      if (headers == null) {
        return null;
      }
      for (Map.Entry<String, java.util.List<String>> entry : headers.entrySet()) {
        if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
          return entry.getValue().isEmpty() ? null : entry.getValue().get(0);
        }
      }
      return null;
    }
  }

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

  private final HttpClient client =
      HttpClient.newBuilder()
          .followRedirects(HttpClient.Redirect.NEVER)
          .connectTimeout(CONNECT_TIMEOUT)
          .build();

  public Response get(URI uri, Map<String, String> headers, Duration timeout) {
    return send("GET", uri, headers, null, null, timeout, HttpResponse.BodyHandlers.ofByteArray());
  }

  public Response head(URI uri, Map<String, String> headers, Duration timeout) {
    return send("HEAD", uri, headers, null, null, timeout, HttpResponse.BodyHandlers.ofByteArray());
  }

  public Response postJson(URI uri, Map<String, String> headers, String json, Duration timeout) {
    return send(
        "POST",
        uri,
        headers,
        json.getBytes(StandardCharsets.UTF_8),
        "application/json",
        timeout,
        HttpResponse.BodyHandlers.ofByteArray());
  }

  public Response postForm(URI uri, Map<String, String> headers, String form, Duration timeout) {
    return send(
        "POST",
        uri,
        headers,
        form.getBytes(StandardCharsets.UTF_8),
        "application/x-www-form-urlencoded",
        timeout,
        HttpResponse.BodyHandlers.ofByteArray());
  }

  public Response postBytes(
      URI uri, Map<String, String> headers, byte[] body, String contentType, Duration timeout) {
    return send(
        "POST", uri, headers, body, contentType, timeout, HttpResponse.BodyHandlers.ofByteArray());
  }

  public Response putBytes(
      URI uri, Map<String, String> headers, byte[] body, String contentType, Duration timeout) {
    return send(
        "PUT", uri, headers, body, contentType, timeout, HttpResponse.BodyHandlers.ofByteArray());
  }

  public Response delete(URI uri, Map<String, String> headers, Duration timeout) {
    return send(
        "DELETE", uri, headers, null, null, timeout, HttpResponse.BodyHandlers.ofByteArray());
  }

  /** Sends a request and returns a classified failure on timeout or connect errors. */
  private Response send(
      String method,
      URI uri,
      Map<String, String> headers,
      byte[] body,
      String contentType,
      Duration timeout,
      HttpResponse.BodyHandler<byte[]> handler) {
    HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(timeout);
    if (headers != null) {
      headers.forEach((name, value) -> {
        if (value != null) {
          builder.header(name, value);
        }
      });
    }
    if (contentType != null) {
      builder.header("Content-Type", contentType);
    }
    if (body != null) {
      builder.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
    } else {
      builder.method(method, HttpRequest.BodyPublishers.noBody());
    }
    long started = System.nanoTime();
    try {
      HttpResponse<byte[]> response = client.send(builder.build(), handler);
      long latency = (System.nanoTime() - started) / 1_000_000L;
      String responseType = response.headers().firstValue("content-type").orElse("");
      return new Response(
          response.statusCode(), responseType, response.body(), latency, response.headers().map());
    } catch (HttpTimeoutException exception) {
      throw new SocialHttpException(
          "SOCIAL_HTTP_TIMEOUT",
          true,
          false,
          "The social provider request timed out after " + timeout.toSeconds() + "s.");
    } catch (IOException exception) {
      throw new SocialHttpException(
          "SOCIAL_HTTP_UNAVAILABLE", true, false, "The social provider could not be reached.");
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new SocialHttpException(
          "SOCIAL_HTTP_UNAVAILABLE", false, false, "The social provider request was interrupted.");
    }
  }

  /** Classified transport failure shared by OAuth and publishing adapters. */
  public static class SocialHttpException extends RuntimeException {
    private final String code;
    private final boolean retryable;
    private final boolean authFailure;

    public SocialHttpException(
        String code, boolean retryable, boolean authFailure, String message) {
      super(message);
      this.code = code;
      this.retryable = retryable;
      this.authFailure = authFailure;
    }

    public String code() {
      return code;
    }

    public boolean retryable() {
      return retryable;
    }

    public boolean authFailure() {
      return authFailure;
    }
  }
}
