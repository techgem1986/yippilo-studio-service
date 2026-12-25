package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

@Tag("integration")
@Tag("phase-1")
class ApiStartupIT extends AbstractIntegrationTest {

  @Autowired private TestRestTemplate rest;
  @Autowired private JdbcClient jdbc;

  @Test
  void readinessProbeReportsUpWithRealDependencies() {
    ResponseEntity<String> response = rest.getForEntity("/actuator/health/readiness", String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody()).contains("\"status\":\"UP\"");
  }

  @Test
  void systemInfoIsPublicAndEchoesRequestId() {
    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Request-Id", "it-correlation-1");

    ResponseEntity<String> response =
        rest.exchange(
            "/api/v1/system/info", HttpMethod.GET, new HttpEntity<>(headers), String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getHeaders().getFirst("X-Request-Id")).isEqualTo("it-correlation-1");
    assertThat(response.getBody())
        .contains("\"service\":\"yippilo-studio-service\"")
        .contains("\"apiVersion\":\"v1\"")
        .contains("\"authenticated\":false");
  }

  @Test
  void unauthenticatedApiRequestIsDeniedWithProblemDetail() {
    ResponseEntity<String> response = rest.getForEntity("/api/v1/workspaces", String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(401);
    assertThat(response.getHeaders().getContentType().toString())
        .contains("application/problem+json");
    assertThat(response.getBody()).contains("\"code\":\"UNAUTHENTICATED\"");
  }

  @Test
  void openApiDocumentIsPublished() {
    ResponseEntity<String> response = rest.getForEntity("/v3/api-docs", String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody()).contains("Yippilo Studio API").contains("/api/v1/system/info");
  }

  @Test
  void flywayCreatedBaselineAndSessionTables() {
    Integer tables =
        jdbc.sql(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' "
                    + "AND table_name IN ('system_settings','audit_logs','notifications',"
                    + "'background_jobs','spring_session','spring_session_attributes')")
            .query(Integer.class)
            .single();

    assertThat(tables).isEqualTo(6);
  }
}
