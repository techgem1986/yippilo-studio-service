package com.yippilo.studio.api.billing;

import com.yippilo.studio.application.billing.BillingLedgerService;
import com.yippilo.studio.domain.billing.BillingAccount;
import com.yippilo.studio.domain.billing.CreditTransaction;
import com.yippilo.studio.domain.billing.ReconciliationEntry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response DTOs for the billing ledger (OpenAPI Billing). */
public final class BillingDtos {

  private BillingDtos() {}

  public record BillingAccountResponse(
      UUID id,
      UUID workspaceId,
      String ledger,
      String currency,
      BigDecimal balance,
      Instant createdAt) {

    public static BillingAccountResponse from(BillingLedgerService.AccountView view) {
      BillingAccount account = view.account();
      return new BillingAccountResponse(
          account.id(),
          account.workspaceId(),
          account.ledger().name(),
          account.currency(),
          view.balance(),
          account.createdAt());
    }
  }

  public record CreditPositionResponse(
      String currency, BigDecimal available, BigDecimal reserved) {}

  public record CreditBalanceResponse(
      List<CreditPositionResponse> managedCredits, boolean gatewayConfigured) {

    public static CreditBalanceResponse from(BillingLedgerService.CreditsView view) {
      return new CreditBalanceResponse(
          view.managedCredits().stream()
              .map(position ->
                  new CreditPositionResponse(
                      position.currency(), position.available(), position.reserved()))
              .toList(),
          view.gatewayConfigured());
    }
  }

  public record CreditTransactionResponse(
      UUID id,
      UUID billingAccountId,
      String ledger,
      String transactionType,
      BigDecimal amount,
      String currency,
      UUID referenceId,
      String description,
      Instant createdAt) {

    public static CreditTransactionResponse from(CreditTransaction transaction) {
      return new CreditTransactionResponse(
          transaction.id(),
          transaction.billingAccountId(),
          transaction.ledger().name(),
          transaction.type().name(),
          transaction.amount(),
          transaction.currency(),
          transaction.referenceId(),
          transaction.description(),
          transaction.createdAt());
    }
  }

  public record CreditTransactionPageResponse(
      List<CreditTransactionResponse> items, int page, int size, long totalElements) {

    public static CreditTransactionPageResponse from(BillingLedgerService.TransactionPage page) {
      return new CreditTransactionPageResponse(
          page.items().stream().map(CreditTransactionResponse::from).toList(),
          page.page(),
          page.size(),
          page.totalElements());
    }
  }

  public record ReconciliationEntryResponse(
      UUID id,
      UUID reservationId,
      UUID referenceId,
      String ledger,
      BigDecimal estimatedAmount,
      BigDecimal actualAmount,
      BigDecimal releasedAmount,
      String currency,
      String outcome,
      Instant createdAt) {

    public static ReconciliationEntryResponse from(ReconciliationEntry entry) {
      return new ReconciliationEntryResponse(
          entry.id(),
          entry.reservationId(),
          entry.referenceId(),
          entry.ledger().name(),
          entry.estimatedAmount(),
          entry.actualAmount(),
          entry.releasedAmount(),
          entry.currency(),
          entry.outcome().name(),
          entry.createdAt());
    }
  }
}
