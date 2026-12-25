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
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Minimal outbound HTTP transport for provider adapters. Uses {@link java.net.http.HttpClient} with
 * redirects disabled (preventing redirect-based SSRF bypass), per-call timeouts, and never logs
 * request headers or bodies that may carry credentials.
 */
@Component
public class ProviderHttpTransport {

  /** Raw provider response with latency; body may be JSON, binary media or an error payload. */
  public record Response(int status, String contentType, byte[] body, long latencyMs) {

    public boolean success() {
      return status >= 200 && status < 300;
    }

    public String text() {
      return body == null ? "" : new String(body, StandardCharsets.UTF_8);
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
      return new Response(response.statusCode(), responseContentType, response.body(), latencyMs);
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
