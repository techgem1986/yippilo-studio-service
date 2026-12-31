package com.yippilo.studio.api.provider;

import static com.yippilo.studio.api.provider.ProviderDtos.AddCredentialRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.BudgetRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.CredentialResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.ModelDiscoveryResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.ProviderHealthResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.ProviderResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.RegisterProviderRequest;
import static com.yippilo.studio.api.provider.ProviderDtos.UpdateProviderRequest;

import com.yippilo.studio.api.web.UserContextResolver;
import com.yippilo.studio.api.web.UserContextResolver.UserContext;
import com.yippilo.studio.application.provider.ProviderHubService;
import com.yippilo.studio.application.provider.ProviderHubService.AddCredentialCommand;
import com.yippilo.studio.application.provider.ProviderHubService.RegisterProviderCommand;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.BudgetPeriod;
import com.yippilo.studio.domain.provider.BudgetScope;
import com.yippilo.studio.domain.provider.Provider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Provider catalog, user credential and discovery endpoints (FR-AI-001..006, FR-AI-015). */
@RestController
@RequestMapping("/api/v1/providers")
@Tag(name = "Providers")
public class ProviderController {

  private final ProviderHubService hubService;
  private final UserContextResolver contextResolver;

  public ProviderController(ProviderHubService hubService, UserContextResolver contextResolver) {
    this.hubService = hubService;
    this.contextResolver = contextResolver;
  }

  @GetMapping
  @Operation(summary = "List providers with health and capabilities")
  public List<ProviderResponse> list(Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return hubService.listProviders(context.userId()).stream().map(ProviderResponse::from).toList();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "Register a provider or custom OpenAI-compatible endpoint")
  public ProviderResponse register(
      @Valid @RequestBody RegisterProviderRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    Provider provider =
        hubService.registerProvider(
            context.userId(),
            context.userId(),
            new RegisterProviderCommand(
                body.providerCode(),
                body.providerName(),
                body.vendor(),
                body.baseUrl(),
                body.authType(),
                body.capabilities()));
    return ProviderResponse.from(provider);
  }

  @GetMapping("/{id}")
  @Operation(summary = "Provider details")
  public ProviderResponse get(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return ProviderResponse.from(hubService.getProvider(context.userId(), id));
  }

  @PatchMapping("/{id}")
  @Operation(summary = "Enable/disable a provider or edit its base URL (SSRF-validated)")
  public ProviderResponse update(
      @PathVariable UUID id,
      @Valid @RequestBody UpdateProviderRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return ProviderResponse.from(
        hubService.updateProvider(
            context.userId(), context.userId(), id, body.baseUrl(), body.enabled()));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "Deregister/delete a provider and its user credentials/models (ADMIN)")
  public ResponseEntity<Void> delete(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    hubService.deleteProvider(context.userId(), context.userId(), id);
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/{id}/models/discover")
  @Operation(summary = "Discover models from the provider API or its static catalog")
  public ModelDiscoveryResponse discoverModels(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return ModelDiscoveryResponse.from(
        hubService.discoverModels(context.userId(), context.userId(), id));
  }

  @PostMapping("/{id}/health")
  @Operation(summary = "Probe provider health and capture a balance snapshot when supported")
  public ProviderHealthResponse health(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return ProviderHealthResponse.from(
        hubService.checkHealth(context.userId(), context.userId(), id));
  }

  @GetMapping("/credentials")
  @Operation(summary = "List credentials with masked secrets only")
  public List<CredentialResponse> listCredentials(
      Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return hubService.listCredentials(context.userId(), context.userId()).stream()
        .map(CredentialResponse::from)
        .toList();
  }

  @PostMapping("/credentials")
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(summary = "Add an encrypted BYOK or MANAGED credential")
  public CredentialResponse addCredential(
      @Valid @RequestBody AddCredentialRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return CredentialResponse.from(
        hubService.addCredential(
            context.userId(),
            context.userId(),
            new AddCredentialCommand(
                body.providerId(),
                body.credentialName(),
                parseBillingMode(body.billingMode()),
                body.apiKey(),
                body.monthlyBudgetUsd())));
  }

  @DeleteMapping("/credentials/{id}")
  @Operation(summary = "Remove a credential and its budget rows")
  public ResponseEntity<Void> deleteCredential(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    hubService.deleteCredential(context.userId(), context.userId(), id);
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/credentials/{id}/validate")
  @Operation(summary = "Validate a credential against the provider")
  public CredentialResponse validateCredential(
      @PathVariable UUID id, Authentication authentication, HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return CredentialResponse.from(
        hubService.validateCredential(context.userId(), context.userId(), id));
  }

  @PutMapping("/credentials/{id}/budget")
  @Operation(summary = "Configure a credential/user/series spending limit")
  public CredentialResponse setCredentialBudget(
      @PathVariable UUID id,
      @Valid @RequestBody BudgetRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    UserContext context = contextResolver.resolve(authentication, request);
    context.requireAdmin();
    return CredentialResponse.from(
        hubService.setCredentialBudget(
            context.userId(),
            context.userId(),
            id,
            parseBudgetScope(body.scope()),
            body.targetId(),
            parseBudgetPeriod(body.period()),
            body.amount(),
            body.currency()));
  }

  private static BillingMode parseBillingMode(String value) {
    try {
      return BillingMode.valueOf(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation(
          "INVALID_BILLING_MODE", "Billing mode must be BYOK or MANAGED.");
    }
  }

  private static BudgetScope parseBudgetScope(String value) {
    if (value == null || value.isBlank()) {
      return BudgetScope.CREDENTIAL;
    }
    try {
      return BudgetScope.valueOf(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation(
          "INVALID_BUDGET_SCOPE", "Budget scope must be USER, CREDENTIAL or SERIES.");
    }
  }

  private static BudgetPeriod parseBudgetPeriod(String value) {
    if (value == null || value.isBlank()) {
      return BudgetPeriod.MONTHLY;
    }
    try {
      return BudgetPeriod.valueOf(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation(
          "INVALID_BUDGET_PERIOD", "Budget period must be DAILY or MONTHLY.");
    }
  }
}
