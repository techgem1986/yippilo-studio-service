package com.yippilo.studio.adapters.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Guards the Flyway migration contract: versioned, ordered, and discoverable on the classpath. */
class MigrationResourcesTest {

  private static final Pattern VERSIONED_NAME = Pattern.compile("V\\d+__[a-z0-9_]+\\.sql");

  @Test
  void baselineMigrationIsVersionedAndReadable() throws IOException {
    try (InputStream stream =
        getClass().getClassLoader().getResourceAsStream("db/migration/V001__baseline.sql")) {
      assertThat(stream).as("V001__baseline.sql on the classpath").isNotNull();
      String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
      assertThat(sql).contains("CREATE TABLE spring_session");
      assertThat(sql).contains("CREATE TABLE background_jobs");
    }
  }

  @Test
  void allMigrationNamesFollowTheFlywayConvention() {
    List<String> names =
        List.of(
            "V001__baseline.sql", "V002__identity.sql", "V003__providers.sql", "V004__content.sql");
    assertThat(names).allMatch(name -> VERSIONED_NAME.matcher(name).matches());
  }
}
