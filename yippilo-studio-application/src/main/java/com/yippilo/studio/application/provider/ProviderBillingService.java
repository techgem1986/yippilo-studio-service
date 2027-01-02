package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.analytics.UsageRange.Preset;
import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingCredentials;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingSettingsService;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Status;
import com.yippilo.studio.domain.provider.Provider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Provider-reported billing for the admin Usage Dashboard. Successful reports are cached for
 * {@link #CACHE_TTL} so opening the dashboard does not hammer provider billing APIs.
 */
public final class ProviderBillingService {

  static final Duration CACHE_TTL = Duration.ofMinutes(15);

  public record ProviderBilling(
      UUID providerId,
      String providerCode,
      String providerName,
      String consoleUrl,
      Instant fetchedAt,
      ProviderBillingReport report) {}

  private record CacheKey(UUID providerId, int access, LocalDate from, LocalDate to) {}

  private final ProviderHubService providerHub;
  private final GoogleCloudBillingSettingsService cloudBilling;
  private final Map<String, ProviderBillingAdapter> adapters;
  private final AdminGuard adminGuard;
  private final Clock clock;
  private final Map<CacheKey, ProviderBilling> cache = new ConcurrentHashMap<>();

  public ProviderBillingService(
      ProviderHubService providerHub,
      GoogleCloudBillingSettingsService cloudBilling,
      List<ProviderBillingAdapter> adapters,
      AdminGuard adminGuard,
      Clock clock) {
    this.providerHub = providerHub;
    this.cloudBilling = cloudBilling;
    this.adapters =
        adapters.stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    ProviderBillingAdapter::providerCode, Function.identity()));
    this.adminGuard = adminGuard;
    this.clock = clock;
  }

  public List<ProviderBilling> report(UUID actorUserId, String range, boolean refresh) {
    adminGuard.requireAdmin(actorUserId);
    Instant now = clock.instant();
    LocalDate to = LocalDate.ofInstant(now, ZoneOffset.UTC);
    LocalDate from =
        LocalDate.ofInstant(now.minus(Preset.parse(range).window()), ZoneOffset.UTC);
    cache.values().removeIf(entry -> entry.fetchedAt().plus(CACHE_TTL).isBefore(now));

    List<ProviderBilling> reports = new ArrayList<>();
    for (Provider provider : providerHub.listProviders(actorUserId)) {
      ProviderBillingAdapter adapter = adapters.get(provider.providerCode());
      if (adapter != null) {
        reportFor(provider, adapter, from, to, now, refresh).ifPresent(reports::add);
      }
    }
    return reports;
  }

  /** Empty when the provider has no usable API key, so it is left off the dashboard. */
  private Optional<ProviderBilling> reportFor(
      Provider provider,
      ProviderBillingAdapter adapter,
      LocalDate from,
      LocalDate to,
      Instant now,
      boolean refresh) {
    try {
      CredentialContext apiCredential = providerHub.billingCredential(provider).orElse(null);
      if (apiCredential == null) {
        return Optional.empty();
      }
      GoogleCloudBillingCredentials cloud = null;
      int access;
      if (adapter.usesApiKey()) {
        access = Objects.hash(apiCredential.apiKey(), apiCredential.baseUrl());
      } else {
        cloud = cloudBilling.credentials().orElse(null);
        if (cloud == null) {
          return Optional.of(
              entry(
                  provider,
                  adapter,
                  now,
                  ProviderBillingReport.withStatus(
                      Status.NOT_CONFIGURED,
                      "Google doesn't expose billing to API keys. Configure Google Cloud billing in"
                          + " Admin Settings.")));
        }
        access = cloud.hashCode();
      }
      CacheKey key = new CacheKey(provider.id(), access, from, to);
      ProviderBilling cached = refresh ? null : cache.get(key);
      if (cached != null) {
        return Optional.of(cached);
      }
      ProviderBilling fresh =
          entry(
              provider,
              adapter,
              now,
              adapter.fetch(new ProviderBillingAdapter.Request(apiCredential, cloud, from, to)));
      if (fresh.report().status() == Status.AVAILABLE) {
        cache.put(key, fresh);
      }
      return Optional.of(fresh);
    } catch (ProviderCallException exception) {
      Status status =
          exception.failureType() == ProviderFailureType.AUTHENTICATION
              ? Status.PERMISSION_REQUIRED
              : Status.UNAVAILABLE;
      return Optional.of(
          entry(
              provider,
              adapter,
              now,
              ProviderBillingReport.withStatus(status, exception.getMessage())));
    } catch (RuntimeException exception) {
      return Optional.of(
          entry(
              provider,
              adapter,
              now,
              ProviderBillingReport.withStatus(
                  Status.UNAVAILABLE, "The billing report could not be loaded.")));
    }
  }

  private static ProviderBilling entry(
      Provider provider,
      ProviderBillingAdapter adapter,
      Instant fetchedAt,
      ProviderBillingReport report) {
    return new ProviderBilling(
        provider.id(),
        provider.providerCode(),
        provider.providerName(),
        adapter.consoleUrl(),
        fetchedAt,
        report);
  }
}
