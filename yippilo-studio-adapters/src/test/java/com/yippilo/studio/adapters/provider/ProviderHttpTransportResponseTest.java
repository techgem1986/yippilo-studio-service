package com.yippilo.studio.adapters.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProviderHttpTransportResponseTest {

  private static ProviderHttpTransport.Response response(Map<String, String> headers) {
    return new ProviderHttpTransport.Response(
        429, "application/json", "{}".getBytes(StandardCharsets.UTF_8), 12L, headers);
  }

  @Test
  void parsesRetryAfterSecondsAndCapsIt() {
    assertThat(response(Map.of("retry-after", "12")).retryAfter())
        .isEqualTo(Duration.ofSeconds(12));
    assertThat(response(Map.of("retry-after", "9999")).retryAfter())
        .isEqualTo(Duration.ofSeconds(300));
    assertThat(response(Map.of("retry-after", "0")).retryAfter()).isEqualTo(Duration.ZERO);
    assertThat(response(Map.of("retry-after", "soon")).retryAfter()).isNull();
    assertThat(response(Map.of()).retryAfter()).isNull();
  }

  @Test
  void parsesRetryAfterHttpDate() {
    String header =
        DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(30));

    Duration delay = response(Map.of("retry-after", header)).retryAfter();

    assertThat(delay).isNotNull();
    assertThat(delay.getSeconds()).isBetween(25L, 31L);
  }

  @Test
  void looksUpHeadersCaseInsensitively() {
    ProviderHttpTransport.Response response = response(Map.of("Retry-After", "7"));
    assertThat(response.header("retry-after")).isEqualTo("7");
    assertThat(response.header("RETRY-AFTER")).isEqualTo("7");
    assertThat(response.header("x-missing")).isNull();
    assertThat(new ProviderHttpTransport.Response(200, "text/plain", new byte[0], 1L).retryAfter())
        .isNull();
  }
}
