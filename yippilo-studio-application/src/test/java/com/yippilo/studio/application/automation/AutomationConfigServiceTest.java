package com.yippilo.studio.application.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.automation.port.AutomationConfigRepository;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.automation.AutomationApprovalMode;
import com.yippilo.studio.domain.automation.AutomationConfig;
import com.yippilo.studio.domain.automation.AutomationFrequency;
import com.yippilo.studio.domain.content.ApprovalMode;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.SeriesBudget;
import com.yippilo.studio.domain.content.SeriesMode;
import com.yippilo.studio.domain.content.SeriesSchedule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * FR-AUTO-001..008 / FR-CONT-001: an omitted approval gate must follow the series policy instead of
 * silently defaulting to MANUAL. The guided journey saves a FULLY_AUTOMATED series and never sends
 * the gates, so a MANUAL default parked every one-time run at SCRIPT_APPROVAL and no video was ever
 * generated.
 */
class AutomationConfigServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-31T03:35:25Z");
  private static final UUID USER_ID = new UUID(0, 1);
  private static final UUID SERIES_ID = new UUID(0, 2);
  private static final UUID CONFIG_ID = new UUID(0, 3);

  private AutomationConfigRepository configRepository;
  private SeriesService seriesService;
  private AuditPort auditPort;
  private AutomationConfigService service;

  @BeforeEach
  void setUp() {
    configRepository = mock(AutomationConfigRepository.class);
    seriesService = mock(SeriesService.class);
    auditPort = mock(AuditPort.class);
    TransactionRunner directTransactions =
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(Supplier<T> work) {
            return work.get();
          }
        };
    service =
        new AutomationConfigService(
            configRepository,
            seriesService,
            auditPort,
            directTransactions,
            () -> CONFIG_ID,
            Clock.fixed(NOW, ZoneOffset.UTC));
    when(configRepository.insert(any())).thenAnswer(call -> call.getArgument(0));
    when(configRepository.update(any())).thenAnswer(call -> call.getArgument(0));
  }

  @Test
  void createFollowsTheSeriesPolicyWhenGatesAreOmitted() {
    givenSeries(ApprovalMode.FULLY_AUTOMATED);

    AutomationConfig created = service.create(USER_ID, USER_ID, command(null, null, null));

    assertThat(created.scriptApproval()).isEqualTo(AutomationApprovalMode.AUTOMATIC);
    assertThat(created.videoApproval()).isEqualTo(AutomationApprovalMode.AUTOMATIC);
    assertThat(created.publishingApproval()).isEqualTo(AutomationApprovalMode.AUTOMATIC);
  }

  @Test
  void createKeepsTheSafeManualGatesForAReviewSeries() {
    givenSeries(ApprovalMode.REVIEW_BEFORE_PUBLISH);

    AutomationConfig created = service.create(USER_ID, USER_ID, command(null, null, null));

    assertThat(created.scriptApproval()).isEqualTo(AutomationApprovalMode.MANUAL);
    assertThat(created.videoApproval()).isEqualTo(AutomationApprovalMode.MANUAL);
    assertThat(created.publishingApproval()).isEqualTo(AutomationApprovalMode.MANUAL);
  }

  @Test
  void createHonoursGatesTheCallerSendsExplicitly() {
    givenSeries(ApprovalMode.FULLY_AUTOMATED);

    AutomationConfig created =
        service.create(USER_ID, USER_ID, command("MANUAL", "AUTOMATIC", "MANUAL"));

    assertThat(created.scriptApproval()).isEqualTo(AutomationApprovalMode.MANUAL);
    assertThat(created.videoApproval()).isEqualTo(AutomationApprovalMode.AUTOMATIC);
    assertThat(created.publishingApproval()).isEqualTo(AutomationApprovalMode.MANUAL);
  }

  @Test
  void updateKeepsTheExistingGatesWhenTheyAreOmitted() {
    AutomationConfig existing =
        config(AutomationApprovalMode.AUTOMATIC, AutomationApprovalMode.MANUAL);
    when(configRepository.findById(CONFIG_ID)).thenReturn(Optional.of(existing));
    givenSeries(ApprovalMode.FULLY_AUTOMATED);

    AutomationConfig updated =
        service.update(USER_ID, USER_ID, CONFIG_ID, command(null, null, null));

    assertThat(updated.scriptApproval()).isEqualTo(AutomationApprovalMode.AUTOMATIC);
    assertThat(updated.videoApproval()).isEqualTo(AutomationApprovalMode.MANUAL);
    assertThat(updated.publishingApproval()).isEqualTo(AutomationApprovalMode.AUTOMATIC);
  }

  @Test
  void oneTimeConfigurationIsNeverGivenAScheduledSlot() {
    when(seriesService.getSeries(USER_ID, USER_ID, SERIES_ID))
        .thenReturn(series(ApprovalMode.FULLY_AUTOMATED, SeriesMode.ONE_TIME));
    when(configRepository.findBySeries(SERIES_ID)).thenReturn(Optional.empty());

    AutomationConfig created = service.create(USER_ID, USER_ID, command(null, null, null));
    assertThat(created.enabled()).isTrue();
    assertThat(created.nextRunAt()).isNull();

    when(configRepository.findById(CONFIG_ID)).thenReturn(Optional.of(created));
    assertThat(service.update(USER_ID, USER_ID, CONFIG_ID, command(null, null, null)).nextRunAt())
        .isNull();
    assertThat(service.resume(USER_ID, USER_ID, CONFIG_ID).nextRunAt()).isNull();
  }

  private void givenSeries(ApprovalMode approvalMode) {
    when(seriesService.getSeries(USER_ID, USER_ID, SERIES_ID)).thenReturn(series(approvalMode));
    when(configRepository.findBySeries(SERIES_ID)).thenReturn(Optional.empty());
  }

  private static AutomationConfigService.SaveCommand command(
      String scriptApproval, String videoApproval, String publishingApproval) {
    return new AutomationConfigService.SaveCommand(
        SERIES_ID,
        true,
        "DAILY",
        "12:00",
        List.of(),
        "UTC",
        List.of(),
        List.of(),
        true,
        scriptApproval,
        videoApproval,
        publishingApproval,
        Map.of());
  }

  private static AutomationConfig config(
      AutomationApprovalMode scriptApproval, AutomationApprovalMode videoApproval) {
    return new AutomationConfig(
        CONFIG_ID,
        USER_ID,
        SERIES_ID,
        true,
        false,
        AutomationFrequency.DAILY,
        LocalTime.of(12, 0),
        List.of(),
        "UTC",
        List.of(),
        List.of(),
        true,
        scriptApproval,
        videoApproval,
        AutomationApprovalMode.AUTOMATIC,
        Map.of(),
        NOW,
        NOW,
        null,
        USER_ID,
        NOW,
        NOW);
  }

  private static ContentSeries series(ApprovalMode approvalMode) {
    return series(approvalMode, SeriesMode.SERIES);
  }

  private static ContentSeries series(ApprovalMode approvalMode, SeriesMode mode) {
    return new ContentSeries(
        SERIES_ID,
        USER_ID,
        "Quick video",
        null,
        "Scary stories",
        "English",
        "Calm",
        "Horror and suspense fans",
        30,
        AspectRatio.PORTRAIT,
        "Creepy Comic",
        "zara",
        List.of(),
        "karaoke",
        List.of(),
        true,
        approvalMode,
        SeriesSchedule.defaultSchedule(),
        SeriesBudget.defaultBudget(),
        NOW,
        NOW,
        mode);
  }
}
