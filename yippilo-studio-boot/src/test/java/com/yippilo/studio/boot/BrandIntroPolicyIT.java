package com.yippilo.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.boot.support.AbstractIntegrationTest;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesMode;
import com.yippilo.studio.domain.content.SeriesSchedule;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoResolution;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Flyway gate for the branding opening policy (V024, P1.2): the migration adds the column to both
 * tables with a TRUE default so existing series keep their welcome frame, and the JDBC mappers
 * round-trip both values — the story-first default and the opt-in welcome frame.
 */
@Tag("integration")
@Tag("phase-4")
class BrandIntroPolicyIT extends AbstractIntegrationTest {

  @Autowired private JdbcClient jdbc;
  @Autowired private ContentSeriesRepository seriesRepository;
  @Autowired private VideoProjectRepository projectRepository;

  @Test
  void theMigrationAddsTheColumnToBothTablesWithTheLegacyDefault() {
    for (String table : List.of("content_series", "video_projects")) {
      var column =
          jdbc.sql(
                  "SELECT column_default, is_nullable FROM information_schema.columns"
                      + " WHERE table_name = ? AND column_name = 'brand_intro_enabled'")
              .param(table)
              .query((rs, row) ->
                  new String[] {rs.getString("column_default"), rs.getString("is_nullable")})
              .optional();
      assertThat(column).as("brand_intro_enabled on %s", table).isPresent();
      assertThat(column.get()[0]).as("default keeps the legacy welcome frame").isEqualTo("true");
      assertThat(column.get()[1]).isEqualTo("NO");
    }
    Integer applied =
        jdbc.sql(
                "SELECT count(*) FROM flyway_schema_history"
                    + " WHERE script = 'V024__brand_intro_policy.sql'")
            .query(Integer.class)
            .single();
    assertThat(applied).isEqualTo(1);
    // V025 (audited quality-gate override) applies against the real database too.
    Integer overrideTable =
        jdbc.sql(
                "SELECT count(*) FROM information_schema.tables"
                    + " WHERE table_name = 'quality_gate_overrides'")
            .query(Integer.class)
            .single();
    assertThat(overrideTable).isEqualTo(1);
  }

  @Test
  void theSeriesMapperRoundTripsBothOpeningPolicies() {
    UUID userId = insertUser();
    UUID storyFirstId = UUID.randomUUID();
    UUID welcomeId = UUID.randomUUID();
    seriesRepository.insert(
        series(storyFirstId, userId, Branding.of(true, "Story First", null, false)));
    seriesRepository.insert(
        series(welcomeId, userId, Branding.of(true, "Welcome Frame", null, true)));

    assertThat(
            seriesRepository
                .findById(storyFirstId)
                .orElseThrow()
                .branding()
                .opensWithWelcomeFrame())
        .as("the story-first default survives the round trip")
        .isFalse();
    assertThat(
            seriesRepository.findById(welcomeId).orElseThrow().branding().opensWithWelcomeFrame())
        .isTrue();
  }

  @Test
  void musicPolicyMigrationPreservesLegacyDefaultAndRoundTripsNewSeries() {
    UUID userId = insertUser();
    ContentSeries legacy = series(UUID.randomUUID(), userId, Branding.NONE);
    ContentSeries noMusic =
        new ContentSeries(
            UUID.randomUUID(), userId, "No music", null, "Branding", "en", "Calm",
            "Everyone", 30, AspectRatio.PORTRAIT, "Cinematic", null, List.of(), "", List.of(),
            true, ApprovalMode.FULLY_AUTOMATED, SeriesSchedule.defaultSchedule(),
            SeriesBudget.defaultBudget(), legacy.createdAt(), legacy.updatedAt(),
            SeriesMode.SERIES, Branding.NONE, false);
    seriesRepository.insert(legacy);
    seriesRepository.insert(noMusic);

    assertThat(seriesRepository.findById(legacy.id()).orElseThrow().generateMusicWhenNoPreset())
        .isTrue();
    ContentSeries restored = seriesRepository.findById(noMusic.id()).orElseThrow();
    assertThat(restored.generateMusicWhenNoPreset()).isFalse();
    seriesRepository.update(restored.withNiche(null, "Branding"));
    assertThat(seriesRepository.findById(noMusic.id()).orElseThrow().generateMusicWhenNoPreset())
        .isFalse();
    String defaultValue =
        jdbc.sql(
                "SELECT column_default FROM information_schema.columns"
                    + " WHERE table_name = 'content_series'"
                    + " AND column_name = 'generate_music_when_no_preset'")
            .query(String.class)
            .single();
    assertThat(defaultValue).isEqualTo("true");
  }

  @Test
  void theVideoProjectMapperRoundTripsBothOpeningPolicies() {
    UUID userId = insertUser();
    UUID storyFirstId = UUID.randomUUID();
    UUID welcomeId = UUID.randomUUID();
    projectRepository.insert(
        project(storyFirstId, userId, Branding.of(true, "Story First", null, false)));
    projectRepository.insert(
        project(welcomeId, userId, Branding.of(true, "Welcome Frame", null, true)));

    assertThat(
            projectRepository
                .findById(storyFirstId)
                .orElseThrow()
                .branding()
                .opensWithWelcomeFrame())
        .isFalse();
    assertThat(
            projectRepository.findById(welcomeId).orElseThrow().branding().opensWithWelcomeFrame())
        .isTrue();
  }

  private UUID insertUser() {
    UUID userId = UUID.randomUUID();
    jdbc.sql(
            "INSERT INTO users (id, email, password_hash, display_name, status) VALUES (?, ?, ?, ?, ?)")
        .params(
            userId,
            "brand-it-" + userId + "@yippilo.local",
            "not-a-real-hash",
            "Brand IT",
            "ACTIVE")
        .update();
    return userId;
  }

  private static ContentSeries series(UUID id, UUID userId, Branding branding) {
    Instant now = Instant.parse("2027-01-01T09:00:00Z");
    return new ContentSeries(
        id,
        userId,
        "Brand series " + id,
        null,
        "Branding",
        "en",
        "Calm",
        "Everyone",
        30,
        AspectRatio.PORTRAIT,
        "Cinematic",
        null,
        List.of(),
        "",
        List.of(),
        true,
        ApprovalMode.FULLY_AUTOMATED,
        SeriesSchedule.defaultSchedule(),
        SeriesBudget.defaultBudget(),
        now,
        now,
        SeriesMode.SERIES,
        branding);
  }

  private static VideoProject project(UUID id, UUID userId, Branding branding) {
    Instant now = Instant.parse("2027-01-01T09:00:00Z");
    return new VideoProject(
        id,
        userId,
        null,
        null,
        "Brand video " + id,
        VideoProductionStatus.DRAFT,
        AspectRatio.PORTRAIT,
        VideoResolution.P1080,
        30,
        1,
        null,
        null,
        SubtitleStyle.WORD_BY_WORD,
        "karaoke",
        false,
        userId,
        now,
        now,
        branding);
  }
}
