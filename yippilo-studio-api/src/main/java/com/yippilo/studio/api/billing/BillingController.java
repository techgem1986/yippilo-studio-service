package com.yippilo.studio.api.billing;

import static com.yippilo.studio.api.billing.BillingDtos.BillingAccountResponse;
import static com.yippilo.studio.api.billing.BillingDtos.CreditBalanceResponse;
import static com.yippilo.studio.api.billing.BillingDtos.CreditTransactionPageResponse;
import static com.yippilo.studio.api.billing.BillingDtos.ReconciliationEntryResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.billing.BillingLedgerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Billing ledger endpoints: accounts, managed credits, immutable transactions, reconciliation. */
@RestController
@RequestMapping("/api/v1/billing")
@Tag(name = "Billing")
public class BillingController {

  private final BillingLedgerService ledgerService;
  private final WorkspaceContextResolver contextResolver;

  public BillingController(
      BillingLedgerService ledgerService, WorkspaceContextResolver contextResolver) {
    this.ledgerService = ledgerService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/accounts")
  @Operation(summary = "Separate BYOK and managed billing accounts")
  public List<BillingAccountResponse> accounts(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ledgerService.accounts(context.userId(), context.workspaceId()).stream()
        .map(BillingAccountResponse::from)
        .toList();
  }

  @GetMapping("/credits")
  @Operation(summary = "Available managed credits per currency")
  public CreditBalanceResponse credits(Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return CreditBalanceResponse.from(
        ledgerService.credits(context.userId(), context.workspaceId()));
  }

  @GetMapping("/transactions")
  @Operation(summary = "Immutable credit ledger entries")
  public CreditTransactionPageResponse transactions(
      @RequestParam(required = false) String ledger,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return CreditTransactionPageResponse.from(
        ledgerService.transactions(context.userId(), context.workspaceId(), ledger, page, size));
  }

  @GetMapping("/reconciliation")
  @Operation(summary = "Billing reconciliation history, actual vs estimated cost")
  public List<ReconciliationEntryResponse> reconciliation(
      Authentication authentication, HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return ledgerService.reconciliation(context.userId(), context.workspaceId()).stream()
        .map(ReconciliationEntryResponse::from)
        .toList();
  }
}
