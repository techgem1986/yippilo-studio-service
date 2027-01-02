package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.billing.BillingLedgerService;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.port.BudgetRepository;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import com.yippilo.studio.application.provider.port.SpendReservationRepository;
import com.yippilo.studio.application.provider.port.UsageRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.OwnerGuard;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.billing.ReconciliationOutcome;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.BudgetLimit;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.GenerationUsage;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ReservationState;
import com.yippilo.studio.domain.provider.SpendReservation;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.UsageSource;
import com.yippilo.studio.domain.provider.UsageStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Atomic spend admission and usage recording before/after every paid provider call (FR-AI-010/012,
 * FR-BILL-004/006/007/008). Admission runs in one transaction: it locks the credential row to
 * serialise concurrent admits, de-duplicates by idempotency key, enforces per-operation token
 * ceilings, checks managed-gateway availability, evaluates every applicable spending limit and
 * inserts a reservation. Settlement debits exactly once; release records a failed usage row.
 */
public final class ProviderAdmissionService {

  /** Inputs required to admit a paid call. */
  public record AdmissionRequest(
      UUID userId,
      UUID credentialId,
      UUID providerId,
      UUID modelId,
      UUID seriesId,
      TaskType task,
      BillingMode billingMode,
      String currency,
      long inputTokensEstimate,
      int maxOutputTokens,
      BigDecimal estimatedCost,
      boolean costKnown,
      String idempotencyKey) {}

  /** Result of admission: the reservation id and its current state. */
  public record AdmissionResult(
      UUID reservationId, String idempotencyKey, ReservationState state) {}

  /** Final usage to reconcile a reservation with. */
  public record SettlementCommand(
      UUID reservationId,
      Integer inputTokens,
      Integer outputTokens,
      BigDecimal quantity,
      String unit,
      BigDecimal estimatedCost,
      BigDecimal actualCost,
      CostType costType,
      UsageSource usageSource,
      boolean costKnown,
      int attempts) {

    public SettlementCommand(
        UUID reservationId,
        Integer inputTokens,
        Integer outputTokens,
        BigDecimal quantity,
        String unit,
        BigDecimal estimatedCost,
        BigDecimal actualCost,
        CostType costType,
        UsageSource usageSource) {
      this(
          reservationId, inputTokens, outputTokens, quantity, unit, estimatedCost, actualCost,
          costType, usageSource, true, 1);
    }
  }

  private final CredentialRepository credentialRepository;
  private final SpendReservationRepository spendRepository;
  private final UsageRepository usageRepository;
  private final BudgetRepository budgetRepository;
  private final ManagedBillingGateway managedBillingGateway;
  private final BillingLedgerService billingLedger;
  private final ProviderLimits limits;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final TransactionRunner transactions;
  private final AuditPort auditPort;
  private final AdminGuard adminGuard;

  public ProviderAdmissionService(
      CredentialRepository credentialRepository,
      SpendReservationRepository spendRepository,
      UsageRepository usageRepository,
      BudgetRepository budgetRepository,
      ManagedBillingGateway managedBillingGateway,
      BillingLedgerService billingLedger,
      ProviderLimits limits,
      IdGenerator idGenerator,
      Clock clock,
      TransactionRunner transactions,
      AuditPort auditPort,
      AdminGuard adminGuard) {
    this.credentialRepository = credentialRepository;
    this.spendRepository = spendRepository;
    this.usageRepository = usageRepository;
    this.budgetRepository = budgetRepository;
    this.managedBillingGateway = managedBillingGateway;
    this.billingLedger = billingLedger;
    this.limits = limits;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.transactions = transactions;
    this.auditPort = auditPort;
    this.adminGuard = adminGuard;
  }

  public AdmissionResult admit(AdmissionRequest request) {
    if (request.inputTokensEstimate() < 0
        || request.inputTokensEstimate() > limits.maxInputTokens()) {
      throw ApplicationException.validation(
          "INPUT_TOKEN_CEILING_EXCEEDED",
          "Estimated input tokens "
              + request.inputTokensEstimate()
              + " exceed the configured per-operation ceiling of "
              + limits.maxInputTokens()
              + ".");
    }
    if (request.maxOutputTokens() < 1 || request.maxOutputTokens() > limits.maxOutputTokens()) {
      throw ApplicationException.validation(
          "OUTPUT_TOKEN_CEILING_EXCEEDED",
          "Requested output tokens must be between 1 and " + limits.maxOutputTokens() + ".");
    }
    String currency = normalizeCurrency(request.currency());
    BigDecimal estimate =
        request.estimatedCost() == null
            ? BigDecimal.ZERO
            : request.estimatedCost().setScale(6, RoundingMode.HALF_UP);
    if (estimate.signum() < 0) {
      throw ApplicationException.validation(
          "INVALID_COST_ESTIMATE", "Estimated cost must be >= 0.");
    }
    String idempotencyKey =
        request.idempotencyKey() == null || request.idempotencyKey().isBlank()
            ? "auto-" + idGenerator.nextId()
            : request.idempotencyKey().trim();
    if (idempotencyKey.length() > 200) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 200 characters.");
    }
    Instant now = clock.instant();
    return transactions.inTransaction(
        () -> admitLocked(request, currency, estimate, idempotencyKey, now));
  }

  private AdmissionResult admitLocked(
      AdmissionRequest request,
      String currency,
      BigDecimal estimate,
      String idempotencyKey,
      Instant now) {
    var existing = spendRepository.findByIdempotencyKey(idempotencyKey);
    if (existing.isPresent()) {
      throw duplicateReservation(existing.get(), request);
    }
    ProviderCredential credential =
        credentialRepository
            .findByIdForUpdate(request.credentialId())
            .orElseThrow(() ->
                ApplicationException.notFound("CREDENTIAL_NOT_FOUND", "Credential not found."));
    var afterLock = spendRepository.findByIdempotencyKey(idempotencyKey);
    if (afterLock.isPresent()) {
      throw duplicateReservation(afterLock.get(), request);
    }
    if (!credential.providerId().equals(request.providerId())) {
      throw ApplicationException.validation(
          "CREDENTIAL_PROVIDER_MISMATCH", "Credential does not belong to the selected provider.");
    }
    if (!credential.enabled()) {
      throw ApplicationException.conflict("CREDENTIAL_DISABLED", "The credential is disabled.");
    }
    if (request.billingMode() != null && credential.billingMode() != request.billingMode()) {
      throw ApplicationException.validation(
          "BILLING_MODE_MISMATCH", "Billing mode does not match the credential.");
    }
    BillingMode billingMode = credential.billingMode();
    if (billingMode == BillingMode.MANAGED) {
      if (!managedBillingGateway.configured()) {
        throw ApplicationException.serviceUnavailable(
            "MANAGED_BILLING_UNAVAILABLE",
            "Managed billing is not configured. Hosted gateway details are required; use a BYOK credential instead.");
      }
      managedBillingGateway
          .credits(request.userId(), currency)
          .ifPresent(credits -> {
            if (credits.available() != null && credits.available().compareTo(estimate) < 0) {
              throw ApplicationException.budgetExhausted(
                  "MANAGED_CREDITS_EXHAUSTED",
                  "Managed credits are insufficient for this operation.");
            }
          });
    }
    List<BudgetLimit> applicable =
        budgetRepository.listByUser(request.userId()).stream()
            .filter(budget -> appliesTo(budget, request))
            .toList();
    if (!applicable.isEmpty() && !request.costKnown()) {
      throw ApplicationException.validation(
          "COST_UNKNOWN_FOR_BUDGET",
          "Model pricing metadata is required when a spending limit is configured. The routed"
              + " model has no pricing snapshot — re-run Discover on its provider (or pick a model"
              + " with listed pricing) so the budget check can estimate this call.");
    }
    for (BudgetLimit budget : applicable) {
      Instant since = BudgetService.periodStart(budget.period(), now);
      BigDecimal spent = committedSpend(budget, since);
      if (spent.add(estimate).compareTo(budget.amount()) > 0) {
        throw ApplicationException.budgetExhausted(
            "BUDGET_EXHAUSTED",
            "The "
                + budget.scope()
                + " "
                + budget.period().name().toLowerCase(Locale.ROOT)
                + " spending limit of "
                + budget.amount().toPlainString()
                + " "
                + budget.currency()
                + " is exhausted.");
      }
    }
    SpendReservation reservation =
        new SpendReservation(
            idGenerator.nextId(),
            request.userId(),
            request.credentialId(),
            request.providerId(),
            request.modelId(),
            request.seriesId(),
            request.task(),
            idempotencyKey,
            currency,
            estimate,
            null,
            ReservationState.RESERVED,
            now,
            now);
    spendRepository.insert(reservation);
    if (billingLedger != null) {
      billingLedger.recordReserve(
          request.userId(),
          billingMode,
          currency,
          estimate,
          reservation.id(),
          "Reservation for " + request.task().name());
    }
    return new AdmissionResult(reservation.id(), idempotencyKey, ReservationState.RESERVED);
  }

  private static ApplicationException duplicateReservation(
      SpendReservation reservation, AdmissionRequest request) {
    if (!reservation.userId().equals(request.userId())
        || !reservation.credentialId().equals(request.credentialId())) {
      return ApplicationException.conflict(
          "IDEMPOTENCY_KEY_REUSED", "This idempotency key belongs to a different request.");
    }
    return switch (reservation.state()) {
      case RESERVED, UNCERTAIN ->
          ApplicationException.conflict(
              "IDEMPOTENCY_KEY_IN_PROGRESS",
              "This provider call may already have run. Check the provider before retrying.");
      case DEBITED ->
          ApplicationException.conflict(
              "IDEMPOTENCY_KEY_ALREADY_COMPLETED", "This provider call already completed.");
      case RELEASED ->
          ApplicationException.conflict(
              "IDEMPOTENCY_KEY_ALREADY_USED", "This provider call has already been attempted.");
    };
  }

  /** Retains the estimated reservation when the provider may have completed or charged. */
  public void markUncertain(UUID reservationId) {
    transactions.inTransaction(() -> {
      SpendReservation reservation =
          spendRepository
              .findByIdForUpdate(reservationId)
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "RESERVATION_NOT_FOUND", "Spend reservation not found."));
      if (reservation.state() == ReservationState.RESERVED) {
        spendRepository.update(reservation.uncertain(clock.instant()));
      }
    });
  }

  public List<SpendReservation> uncertainReservations(UUID actorUserId, UUID userId) {
    OwnerGuard.requireOwner(userId, actorUserId);
    return spendRepository.listUncertainByUser(userId);
  }

  public List<SpendReservation> adminUncertainReservations(UUID actorUserId) {
    adminGuard.requireAdmin(actorUserId);
    return spendRepository.listUncertain();
  }

  public void adminResolveUncertain(
      UUID actorUserId, UUID reservationId, BigDecimal actualCost, String reason) {
    adminGuard.requireAdmin(actorUserId);
    transactions.inTransaction(() -> {
      SpendReservation reservation =
          spendRepository
              .findByIdForUpdate(reservationId)
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "RESERVATION_NOT_FOUND", "Spend reservation not found."));
      resolveUncertainForUser(actorUserId, reservation.userId(), reservationId, actualCost, reason);
    });
  }

  /** Records an owner-attested provider charge after the provider's records have been checked. */
  public void resolveUncertain(
      UUID actorUserId, UUID userId, UUID reservationId, BigDecimal actualCost, String reason) {
    OwnerGuard.requireOwner(userId, actorUserId);
    resolveUncertainForUser(actorUserId, userId, reservationId, actualCost, reason);
  }

  private void resolveUncertainForUser(
      UUID actorUserId, UUID userId, UUID reservationId, BigDecimal actualCost, String reason) {
    if (actualCost == null
        || actualCost.signum() < 0
        || actualCost.compareTo(new BigDecimal("99999999.999999")) > 0
        || actualCost.stripTrailingZeros().scale() > 6) {
      throw ApplicationException.validation(
          "INVALID_CONFIRMED_COST",
          "Confirmed cost must be non-negative with at most six decimal places.");
    }
    if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
      throw ApplicationException.validation(
          "INVALID_RECONCILIATION_REASON", "A reason of at most 500 characters is required.");
    }
    BigDecimal cost = actualCost.setScale(6, RoundingMode.UNNECESSARY);
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      SpendReservation reservation =
          spendRepository
              .findByIdForUpdate(reservationId)
              .filter(candidate -> candidate.userId().equals(userId))
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "RESERVATION_NOT_FOUND", "Spend reservation not found."));
      if (reservation.state() != ReservationState.UNCERTAIN) {
        throw ApplicationException.conflict(
            "RESERVATION_NOT_UNCERTAIN", "Only uncertain provider calls can be reconciled.");
      }
      ProviderCredential credential =
          credentialRepository
              .findById(reservation.credentialId())
              .orElseThrow(() ->
                  ApplicationException.notFound("CREDENTIAL_NOT_FOUND", "Credential not found."));
      if (credential.billingMode() != BillingMode.BYOK) {
        throw ApplicationException.conflict(
            "MANAGED_RECONCILIATION_UNAVAILABLE",
            "Managed provider charges require gateway reconciliation.");
      }
      spendRepository.update(reservation.settled(cost, now));
      BigDecimal released = reservation.reservedAmount().subtract(cost).max(BigDecimal.ZERO);
      if (billingLedger != null) {
        billingLedger.recordDebit(
            userId,
            BillingMode.BYOK,
            reservation.currency(),
            cost,
            reservation.id(),
            "Owner-confirmed provider charge");
        billingLedger.recordRelease(
            userId,
            BillingMode.BYOK,
            reservation.currency(),
            released,
            reservation.id(),
            "Unused reservation after owner confirmation");
        billingLedger.recordReconciliation(
            userId,
            reservation.id(),
            reservation.id(),
            BillingMode.BYOK,
            reservation.reservedAmount(),
            cost,
            released,
            reservation.currency(),
            ReconciliationOutcome.RECONCILED);
      }
      usageRepository.insert(
          new GenerationUsage(
              idGenerator.nextId(),
              userId,
              reservation.credentialId(),
              reservation.providerId(),
              reservation.modelId(),
              reservation.task(),
              BillingMode.BYOK,
              UsageStatus.FAILED,
              "OUTCOME_UNCERTAIN",
              null,
              null,
              null,
              null,
              reservation.reservedAmount(),
              cost,
              CostType.ACTUAL,
              UsageSource.USER_REPORTED,
              reservation.currency(),
              reservation.idempotencyKey(),
              reservation.id(),
              null,
              now));
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "PROVIDER_COST_CONFIRMED",
              "spend_reservation",
              reservation.id().toString(),
              Map.of(
                  "reason",
                  reason.trim(),
                  "confirmedCost",
                  cost.toPlainString(),
                  "currency",
                  reservation.currency())));
    });
  }

  public void settle(SettlementCommand command) {
    if (command.reservationId() == null) {
      throw ApplicationException.validation("INVALID_RESERVATION", "Reservation id is required.");
    }
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      SpendReservation reservation =
          spendRepository
              .findByIdForUpdate(command.reservationId())
              .orElseThrow(() ->
                  ApplicationException.notFound(
                      "RESERVATION_NOT_FOUND", "Spend reservation not found."));
      if (reservation.state() != ReservationState.RESERVED) {
        return; // already settled or released: idempotent, never double-charge
      }
      CostType costType =
          command.costType() != null
              ? command.costType()
              : command.actualCost() != null ? CostType.ACTUAL : CostType.ESTIMATED;
      BigDecimal estimated =
          command.estimatedCost() == null ? reservation.reservedAmount() : command.estimatedCost();
      BigDecimal finalAmount =
          switch (costType) {
            case ACTUAL -> command.actualCost() == null ? estimated : command.actualCost();
            case ESTIMATED -> estimated;
          };
      spendRepository.update(reservation.settled(finalAmount, now));
      if (billingLedger != null) {
        BillingMode ledgerMode =
            credentialRepository
                .findById(reservation.credentialId())
                .map(ProviderCredential::billingMode)
                .orElse(BillingMode.BYOK);
        BigDecimal released = reservation.reservedAmount().subtract(finalAmount);
        if (released.signum() < 0) {
          released = BigDecimal.ZERO;
        }
        billingLedger.recordDebit(
            reservation.userId(),
            ledgerMode,
            reservation.currency(),
            finalAmount,
            reservation.id(),
            "Settled " + reservation.task().name() + " (" + costType.name() + ")");
        if (released.signum() > 0) {
          billingLedger.recordRelease(
              reservation.userId(),
              ledgerMode,
              reservation.currency(),
              released,
              reservation.id(),
              "Unused reservation released");
        }
        billingLedger.recordReconciliation(
            reservation.userId(),
            reservation.id(),
            reservation.id(),
            ledgerMode,
            reservation.reservedAmount(),
            finalAmount,
            released,
            reservation.currency(),
            ReconciliationOutcome.RECONCILED);
      }
      if (!usageRepository.existsForReservation(reservation.id())) {
        ProviderCredential credential =
            credentialRepository
                .findById(reservation.credentialId())
                .orElseThrow(() ->
                    ApplicationException.notFound(
                        "CREDENTIAL_NOT_FOUND", "Credential not found for reservation."));
        usageRepository.insert(
            new GenerationUsage(
                idGenerator.nextId(),
                reservation.userId(),
                reservation.credentialId(),
                reservation.providerId(),
                reservation.modelId(),
                reservation.task(),
                credential.billingMode(),
                UsageStatus.SUCCEEDED,
                null,
                command.inputTokens(),
                command.outputTokens(),
                command.quantity(),
                command.unit(),
                estimated,
                command.actualCost(),
                costType,
                command.usageSource() == null ? UsageSource.ESTIMATED : command.usageSource(),
                reservation.currency(),
                reservation.idempotencyKey(),
                reservation.id(),
                null,
                now,
                command.costKnown(),
                command.attempts()));
      }
    });
  }

  public void release(UUID reservationId, String failureClass) {
    release(reservationId, failureClass, 1);
  }

  public void release(UUID reservationId, String failureClass, int attempts) {
    if (reservationId == null) {
      return;
    }
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      var locked = spendRepository.findByIdForUpdate(reservationId);
      if (locked.isEmpty()) {
        return;
      }
      SpendReservation reservation = locked.get();
      if (reservation.state() == ReservationState.RESERVED) {
        spendRepository.update(reservation.released(now));
        if (billingLedger != null) {
          BillingMode ledgerMode =
              credentialRepository
                  .findById(reservation.credentialId())
                  .map(ProviderCredential::billingMode)
                  .orElse(BillingMode.BYOK);
          billingLedger.recordRelease(
              reservation.userId(),
              ledgerMode,
              reservation.currency(),
              reservation.reservedAmount(),
              reservation.id(),
              "Reservation released"
                  + (failureClass == null || failureClass.isBlank()
                      ? ""
                      : " (" + failureClass + ")"));
          billingLedger.recordReconciliation(
              reservation.userId(),
              reservation.id(),
              reservation.id(),
              ledgerMode,
              reservation.reservedAmount(),
              null,
              reservation.reservedAmount(),
              reservation.currency(),
              failureClass == null || failureClass.isBlank()
                  ? ReconciliationOutcome.RELEASED
                  : ReconciliationOutcome.FAILED);
        }
      }
      if (!usageRepository.existsForReservation(reservation.id())) {
        ProviderCredential credential =
            credentialRepository.findById(reservation.credentialId()).orElse(null);
        usageRepository.insert(
            new GenerationUsage(
                idGenerator.nextId(),
                reservation.userId(),
                reservation.credentialId(),
                reservation.providerId(),
                reservation.modelId(),
                reservation.task(),
                credential == null ? BillingMode.BYOK : credential.billingMode(),
                UsageStatus.FAILED,
                truncate(failureClass, 32),
                null,
                null,
                null,
                null,
                BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP),
                null,
                CostType.ESTIMATED,
                UsageSource.ESTIMATED,
                reservation.currency(),
                reservation.idempotencyKey(),
                reservation.id(),
                null,
                now,
                true,
                attempts));
      }
    });
  }

  private static boolean appliesTo(BudgetLimit budget, AdmissionRequest request) {
    return switch (budget.scope()) {
      case USER -> budget.targetId() == null || budget.targetId().equals(request.userId());
      case CREDENTIAL -> request.credentialId().equals(budget.targetId());
      case SERIES -> request.seriesId() != null && request.seriesId().equals(budget.targetId());
    };
  }

  private BigDecimal committedSpend(BudgetLimit budget, Instant since) {
    BigDecimal spend =
        switch (budget.scope()) {
          case USER -> spendRepository.sumByUserSince(budget.userId(), since);
          case CREDENTIAL -> spendRepository.sumByCredentialSince(budget.targetId(), since);
          case SERIES -> spendRepository.sumBySeriesSince(budget.targetId(), since);
        };
    return spend == null ? BigDecimal.ZERO : spend;
  }

  private static String normalizeCurrency(String value) {
    if (value == null || value.isBlank()) {
      return "USD";
    }
    String upper = value.trim().toUpperCase(Locale.ROOT);
    if (!upper.matches("[A-Z]{3}")) {
      throw ApplicationException.validation(
          "INVALID_CURRENCY", "Currency must be a 3-letter ISO code.");
    }
    return upper;
  }

  private static String truncate(String value, int max) {
    if (value == null || value.isBlank()) {
      return null;
    }
    String upper = value.trim().toUpperCase(Locale.ROOT);
    return upper.length() > max ? upper.substring(0, max) : upper;
  }
}
