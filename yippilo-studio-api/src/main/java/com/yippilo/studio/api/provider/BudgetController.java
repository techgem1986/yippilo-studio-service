package com.yippilo.studio.api.provider;

import static com.yippilo.studio.api.provider.ProviderDtos.BudgetRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.BudgetResponse;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.provider.BudgetService;
import com.yippilo.studio.application.provider.BudgetService.BudgetCommand;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** User/credential/series spending limit configuration (FR-AI-012, FR-BILL-007/011). */
@RestController
@RequestMapping("/api/v1/billing/budgets")
@Tag(name = "Billing")
public class BudgetController {

  private final BudgetService budgetService;
  private final UserContextResolver contextResolver;

  public BudgetController(BudgetService budgetService, UserContextResolver contextResolver) {
    this.budgetService = budgetService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "Configured spending limits with current-period spend")
  public List<BudgetResponse> list(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return budgetService.list(context.userId(), context.userId()).stream()
        .map(BudgetResponse::from)
        .toList();
  }

  @PutMapping
  @Operation(summary = "Configure or update a spending limit")
  public BudgetResponse set(
      @Valid @RequestBody BudgetRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    if (body.scope() == null) {
      throw ApplicationException.validation("INVALID_BUDGET_SCOPE", "Budget scope is required.");
    }
    BudgetScope scope;
    try {
      scope = BudgetScope.valueOf(body.scope());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation(
          "INVALID_BUDGET_SCOPE", "Budget scope must be USER, CREDENTIAL or SERIES.");
    }
    BudgetPeriod period;
    try {
      period = body.period() == null ? BudgetPeriod.MONTHLY : BudgetPeriod.valueOf(body.period());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation(
          "INVALID_BUDGET_PERIOD", "Budget period must be DAILY or MONTHLY.");
    }
    return BudgetResponse.from(
        budgetService.setBudget(
            context.userId(),
            context.userId(),
            new BudgetCommand(scope, body.targetId(), period, body.amount(), body.currency())));
  }
}
