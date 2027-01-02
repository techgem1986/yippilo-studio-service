package com.yippilo.studio.api.billing;

import static com.yippilo.studio.api.billing.BillingDtos.BillingAccountResponse;
import static com.yippilo.studio.api.billing.BillingDtos.CreditBalanceResponse;
import static com.yippilo.studio.api.billing.BillingDtos.CreditTransactionPageResponse;
import static com.yippilo.studio.api.billing.BillingDtos.ReconciliationEntryResponse;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.billing.BillingLedgerService;
import com.yippilo.studio.application.provider.ProviderAdmissionService;
import com.yippilo.studio.domain.provider.SpendReservation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Billing ledger endpoints: accounts, managed credits, immutable transactions, reconciliation. */
@RestController
@RequestMapping("/api/v1/billing")
@Tag(name = "Billing")
public class BillingController {

  private final BillingLedgerService ledgerService;
  private final UserContextResolver contextResolver;
  private final ProviderAdmissionService admissionService;

  public BillingController(
      BillingLedgerService ledgerService,
      UserContextResolver contextResolver,
      ProviderAdmissionService admissionService) {
    this.ledgerService = ledgerService;
    this.contextResolver = contextResolver;
    this.admissionService = admissionService;
  }

  public record UncertainReservationResponse(
      UUID id,
      UUID userId,
      UUID providerId,
      UUID credentialId,
      UUID seriesId,
      String task,
      BigDecimal reservedAmount,
      String currency,
      Instant createdAt) {
    static UncertainReservationResponse from(SpendReservation reservation) {
      return new UncertainReservationResponse(
          reservation.id(),
          reservation.userId(),
          reservation.providerId(),
          reservation.credentialId(),
          reservation.seriesId(),
          reservation.task().name(),
          reservation.reservedAmount(),
          reservation.currency(),
          reservation.createdAt());
    }
  }

  public record ConfirmedCostRequest(BigDecimal actualCost, String reason) {}

  @GetMapping("/uncertain-reservations")
  @Operation(summary = "Provider calls whose charges require review")
  public List<UncertainReservationResponse> uncertainReservations(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return admissionService.adminUncertainReservations(context.userId()).stream()
        .map(UncertainReservationResponse::from)
        .toList();
  }

  @PostMapping("/uncertain-reservations/{id}/confirm-cost")
  @Operation(summary = "Record an owner-confirmed provider charge after checking provider records")
  public ResponseEntity<Void> confirmCost(
      @PathVariable UUID id,
      @RequestBody ConfirmedCostRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    admissionService.adminResolveUncertain(context.userId(), id, body.actualCost(), body.reason());
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/accounts")
  @Operation(summary = "Separate BYOK and managed billing accounts")
  public List<BillingAccountResponse> accounts(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return ledgerService.accounts(context.userId(), context.userId()).stream()
        .map(BillingAccountResponse::from)
        .toList();
  }

  @GetMapping("/credits")
  @Operation(summary = "Available managed credits per currency")
  public CreditBalanceResponse credits(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return CreditBalanceResponse.from(ledgerService.credits(context.userId(), context.userId()));
  }

  @GetMapping("/transactions")
  @Operation(summary = "Immutable credit ledger entries")
  public CreditTransactionPageResponse transactions(
      @RequestParam(required = false) String ledger,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return CreditTransactionPageResponse.from(
        ledgerService.transactions(context.userId(), context.userId(), ledger, page, size));
  }

  @GetMapping("/reconciliation")
  @Operation(summary = "Billing reconciliation history, actual vs estimated cost")
  public List<ReconciliationEntryResponse> reconciliation(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    return ledgerService.reconciliation(context.userId(), context.userId()).stream()
        .map(ReconciliationEntryResponse::from)
        .toList();
  }
}
