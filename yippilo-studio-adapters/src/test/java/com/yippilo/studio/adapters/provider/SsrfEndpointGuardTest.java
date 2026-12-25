package com.yippilo.studio.adapters.provider;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.shared.ApplicationException;
import java.net.URI;
import org.junit.jupiter.api.Test;

class SsrfEndpointGuardTest {

  @Test
  void rejectsLoopbackPrivateMetadataAndNonHttpsEndpointsByDefault() {
    SsrfEndpointGuard guard = new SsrfEndpointGuard(false);
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("http://127.0.0.1:8080/v1")))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("UNSAFE_ENDPOINT");
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("https://localhost/v1")))
        .isInstanceOf(ApplicationException.class);
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("http://api.example.com/v1")))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("HTTPS");
    assertThatThrownBy(
            () -> guard.validateRegistration(URI.create("https://169.254.169.254/latest")))
        .isInstanceOf(ApplicationException.class);
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("https://10.0.0.5/v1")))
        .isInstanceOf(ApplicationException.class);
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("https://service.internal/v1")))
        .isInstanceOf(ApplicationException.class);
    assertThatThrownBy(
            () -> guard.validateRegistration(URI.create("https://user:pass@api.example.com/v1")))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("credentials");
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("ftp://api.example.com/v1")))
        .isInstanceOf(ApplicationException.class);
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("file:///etc/passwd")))
        .isInstanceOf(ApplicationException.class);
  }

  @Test
  void acceptsPublicHttpsEndpoints() {
    SsrfEndpointGuard guard = new SsrfEndpointGuard(false);
    guard.validateRegistration(URI.create("https://generativelanguage.googleapis.com"));
    guard.validateRegistration(URI.create("https://93.184.216.34/v1"));
    guard.validateForCall(URI.create("https://93.184.216.34/v1"));
  }

  @Test
  void permitsLoopbackOnlyWhenExplicitlyEnabled() {
    SsrfEndpointGuard guard = new SsrfEndpointGuard(true);
    guard.validateRegistration(URI.create("http://127.0.0.1:9999/v1"));
    guard.validateForCall(URI.create("http://127.0.0.1:9999/v1"));
    guard.validateRegistration(URI.create("http://localhost:9999/v1"));
    // private non-loopback addresses stay blocked even with the loopback profile
    assertThatThrownBy(() -> guard.validateRegistration(URI.create("https://10.0.0.5/v1")))
        .isInstanceOf(ApplicationException.class);
  }
}
