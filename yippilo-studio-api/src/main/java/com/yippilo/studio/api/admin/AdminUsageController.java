package com.yippilo.studio.api.admin;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.analytics.AdminUsageModels;
import com.yippilo.studio.application.analytics.AdminUsageService;
import com.yippilo.studio.application.analytics.ExchangeRateService;
import com.yippilo.studio.application.provider.ProviderBillingService;
import java.util.List;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin Usage Dashboard (persona 2): usage, spend and ROI across all user accounts. */
@RestController
@RequestMapping("/api/v1/admin/usage")
@Tag(name = "Admin")
public class AdminUsageController {

  private final AdminUsageService usageService;
  private final ProviderBillingService billingService;
  private final ExchangeRateService exchangeRateService;
  private final UserContextResolver contextResolver;

  public AdminUsageController(
      AdminUsageService usageService,
      ProviderBillingService billingService,
      ExchangeRateService exchangeRateService,
      UserContextResolver contextResolver) {
    this.usageService = usageService;
    this.billingService = billingService;
    this.exchangeRateService = exchangeRateService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/exchange-rate")
  @Operation(summary = "USD to INR rate used to display costs, refreshed every 12 hours")
  public ExchangeRateService.ExchangeRate exchangeRate(
      Authentication authentication, HttpServletRequest request) {
    contextResolver.resolve(authentication, request).requireAdmin();
    return exchangeRateService.usdToInr();
  }

  @GetMapping("/overview")
  @Operation(
      summary =
          "Platform usage overview: videos created vs published, total usage, total spend with a"
              + " time-range filter, average cost per video and API-wise consumption")
  public AdminUsageModels.Overview overview(
      @RequestParam(required = false) String range,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          Instant from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          Instant to,
      @RequestParam(required = false) String bucket,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return usageService.overview(context.userId(), from, to, range, bucket);
  }

  @GetMapping("/billing")
  @Operation(
      summary =
          "Billing and usage as reported by each configured AI provider, cached for 15 minutes")
  public List<ProviderBillingService.ProviderBilling> billing(
      @RequestParam(required = false) String range,
      @RequestParam(defaultValue = "false") boolean refresh,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return billingService.report(context.userId(), range, refresh);
  }
}
