package com.yippilo.studio.application.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.BudgetLimit;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ReservationState;
import com.yippilo.studio.domain.provider.SpendReservation;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProviderAdmissionServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");
  private static final UUID USER_ID = new UUID(0, 1);
  private static final UUID PROVIDER_ID = new UUID(0, 2);
  private static final UUID CREDENTIAL_ID = new UUID(0, 3);
  private static final UUID MODEL_ID = new UUID(0, 4);

  private CredentialRepository credentialRepository;
  private SpendReservationRepository spendRepository;
  private UsageRepository usageRepository;
  private BudgetRepository budgetRepository;
  private ManagedBillingGateway gateway;
  private ProviderAdmissionService service;

  @BeforeEach
  void setUp() {
    credentialRepository = mock(CredentialRepository.class);
    spendRepository = mock(SpendReservationRepository.class);
    usageRepository = mock(UsageRepository.class);
    budgetRepository = mock(BudgetRepository.class);
    gateway = mock(ManagedBillingGateway.class);
    when(gateway.configured()).thenReturn(false);
    when(budgetRepository.listByUser(USER_ID)).thenReturn(List.of());
    when(spendRepository.findByIdempotencyKey(anyString())).thenReturn(Optional.empty());
    AtomicInteger counter = new AtomicInteger();
    TransactionRunner inline =
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(Supplier<T> work) {
            return work.get();
          }
        };
    service =
        new ProviderAdmissionService(
            credentialRepository,
            spendRepository,
            usageRepository,
            budgetRepository,
            gateway,
            null,
            new ProviderLimits(1000, 500, Duration.ZERO),
            () -> new UUID(0, counter.incrementAndGet()),
            Clock.fixed(NOW, ZoneOffset.UTC),
            inline,
            mock(com.yippilo.studio.application.shared.port.AuditPort.class),
            mock(com.yippilo.studio.application.identity.AdminGuard.class));
  }

  private ProviderCredential credential(BillingMode mode) {
    return new ProviderCredential(
        CREDENTIAL_ID,
        USER_ID,
        PROVIDER_ID,
        "primary",
        mode,
        new byte[] {1, 2, 3},
        "sk-********abcd",
        "k1",
        ValidationStatus.VALID,
        NOW,
        true,
        UUID.randomUUID(),
        NOW,
        NOW);
  }

  private ProviderAdmissionService.AdmissionRequest request(
      BillingMode mode,
      long inputTokens,
      int outputTokens,
      BigDecimal estimate,
      boolean costKnown) {
    return new ProviderAdmissionService.AdmissionRequest(
        USER_ID,
        CREDENTIAL_ID,
        PROVIDER_ID,
        MODEL_ID,
        null,
        TaskType.TOPIC_IDEATION,
        mode,
        "USD",
        inputTokens,
        outputTokens,
        estimate,
        costKnown,
        "idem-1");
  }

  @Test
  void rejectsRequestsAboveTokenCeilingsBeforeTouchingSpend() {
    assertThatThrownBy(
            () -> service.admit(request(BillingMode.BYOK, 1001, 10, BigDecimal.ZERO, true)))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("INPUT_TOKEN_CEILING_EXCEEDED");
    assertThatThrownBy(
            () -> service.admit(request(BillingMode.BYOK, 10, 501, BigDecimal.ZERO, true)))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("OUTPUT_TOKEN_CEILING_EXCEEDED");
    verify(spendRepository, never()).insert(any());
  }

  @Test
  void managedBillingIsBlockedExplicitlyWhenGatewayIsNotConfigured() {
    when(credentialRepository.findByIdForUpdate(CREDENTIAL_ID))
        .thenReturn(Optional.of(credential(BillingMode.MANAGED)));
    assertThatThrownBy(
            () -> service.admit(request(BillingMode.MANAGED, 10, 10, BigDecimal.ZERO, true)))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("MANAGED_BILLING_UNAVAILABLE");
    verify(spendRepository, never()).insert(any());
  }

  @Test
  void budgetExhaustionBlocksReservationAndReportsScope() {
    when(credentialRepository.findByIdForUpdate(CREDENTIAL_ID))
        .thenReturn(Optional.of(credential(BillingMode.BYOK)));
    BudgetLimit limit =
        new BudgetLimit(
            UUID.randomUUID(),
            USER_ID,
            BudgetScope.CREDENTIAL,
            CREDENTIAL_ID,
            BudgetPeriod.MONTHLY,
            new BigDecimal("0.10"),
            "USD",
            NOW);
    when(budgetRepository.listByUser(USER_ID)).thenReturn(List.of(limit));
    when(spendRepository.sumByCredentialSince(any(), any())).thenReturn(new BigDecimal("0.090000"));
    assertThatThrownBy(() ->
            service.admit(request(BillingMode.BYOK, 10, 10, new BigDecimal("0.020000"), true)))
        .isInstanceOf(ApplicationException.class)
        .satisfies(exception -> {
          ApplicationException applicationException = (ApplicationException) exception;
          assertThat(applicationException.code()).isEqualTo("BUDGET_EXHAUSTED");
          assertThat(applicationException.category()).isEqualTo(ErrorCategory.BUDGET_EXHAUSTED);
        });
    verify(spendRepository, never()).insert(any());
  }

  @Test
  void unknownCostIsRejectedWhileABudgetExists() {
    when(credentialRepository.findByIdForUpdate(CREDENTIAL_ID))
        .thenReturn(Optional.of(credential(BillingMode.BYOK)));
    BudgetLimit limit =
        new BudgetLimit(
            UUID.randomUUID(),
            USER_ID,
            BudgetScope.USER,
            null,
            BudgetPeriod.DAILY,
            new BigDecimal("5.00"),
            "USD",
            NOW);
    when(budgetRepository.listByUser(USER_ID)).thenReturn(List.of(limit));
    assertThatThrownBy(
            () -> service.admit(request(BillingMode.BYOK, 10, 10, BigDecimal.ZERO, false)))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("COST_UNKNOWN_FOR_BUDGET");
  }

  @Test
  void existingReservationCannotStartASecondProviderCall() {
    when(credentialRepository.findByIdForUpdate(CREDENTIAL_ID))
        .thenReturn(Optional.of(credential(BillingMode.BYOK)));
    SpendReservation existing =
        new SpendReservation(
            UUID.randomUUID(),
            USER_ID,
            CREDENTIAL_ID,
            PROVIDER_ID,
            MODEL_ID,
            null,
            TaskType.TOPIC_IDEATION,
            "idem-1",
            "USD",
            new BigDecimal("0.010000"),
            null,
            ReservationState.RESERVED,
            NOW,
            NOW);
    when(spendRepository.findByIdempotencyKey("idem-1")).thenReturn(Optional.of(existing));
    assertThatThrownBy(() ->
            service.admit(request(BillingMode.BYOK, 10, 10, new BigDecimal("0.010000"), true)))
        .isInstanceOfSatisfying(
            ApplicationException.class,
            error -> assertThat(error.code()).isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS"));
    verify(spendRepository, never()).insert(any());
  }

  @Test
  void uncertainProviderOutcomeKeepsItsReservationWithoutClaimingACharge() {
    UUID reservationId = UUID.randomUUID();
    SpendReservation reserved =
        new SpendReservation(
            reservationId,
            USER_ID,
            CREDENTIAL_ID,
            PROVIDER_ID,
            MODEL_ID,
            null,
            TaskType.TOPIC_IDEATION,
            "idem-1",
            "USD",
            new BigDecimal("0.010000"),
            null,
            ReservationState.RESERVED,
            NOW,
            NOW);
    when(spendRepository.findByIdForUpdate(reservationId)).thenReturn(Optional.of(reserved));

    service.markUncertain(reservationId);

    verify(spendRepository).update(reserved.uncertain(NOW));
    verify(usageRepository, never()).insert(any());
  }

  @Test
  void admissionReservesEstimatedSpendForByokWhenBudgetAllows() {
    when(credentialRepository.findByIdForUpdate(CREDENTIAL_ID))
        .thenReturn(Optional.of(credential(BillingMode.BYOK)));
    BudgetLimit limit =
        new BudgetLimit(
            UUID.randomUUID(),
            USER_ID,
            BudgetScope.CREDENTIAL,
            CREDENTIAL_ID,
            BudgetPeriod.MONTHLY,
            new BigDecimal("1.00"),
            "USD",
            NOW);
    when(budgetRepository.listByUser(USER_ID)).thenReturn(List.of(limit));
    when(spendRepository.sumByCredentialSince(any(), any())).thenReturn(BigDecimal.ZERO);
    ProviderAdmissionService.AdmissionResult result =
        service.admit(request(BillingMode.BYOK, 10, 10, new BigDecimal("0.050000"), true));
    assertThat(result.state()).isEqualTo(ReservationState.RESERVED);
    assertThat(result.idempotencyKey()).isEqualTo("idem-1");
    verify(spendRepository).insert(any(SpendReservation.class));
  }
}
