package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.boot.support.TestContainersSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/** The same executable must start in the non-web worker role with the shared persistence stack. */
@Tag("integration")
@Tag("phase-1")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "spring.profiles.active=test,worker")
@ActiveProfiles({"test", "worker"})
class WorkerRoleStartupIT extends TestContainersSupport {

  @Autowired private Environment environment;
  @Autowired private JdbcClient jdbc;

  @Test
  void workerRoleRunsWithoutAWebServerAndReachesTheDatabase() {
    assertThat(environment.getProperty("spring.main.web-application-type")).isEqualTo("none");
    assertThat(environment.getProperty("yippilo.runtime.role")).isEqualTo("worker");
    assertThat(jdbc.sql("SELECT 1").query(Integer.class).single()).isEqualTo(1);
  }
}
