package com.yippilo.studio.application.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingSettingsService;
import com.yippilo.studio.application.provider.billing.ProviderBillingAdapter;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport;
import com.yippilo.studio.application.provider.billing.ProviderBillingReport.Status;
import com.yippilo.studio.domain.provider.Provider;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProviderBillingServiceTest {

  private final ProviderHubService hub = mock(ProviderHubService.class);
  private final ProviderBillingAdapter adapter = mock(ProviderBillingAdapter.class);
  private final Provider provider = mock(Provider.class);

  private ProviderBillingService service() {
    when(provider.id()).thenReturn(UUID.randomUUID());
    when(provider.providerCode()).thenReturn("elevenlabs");
    when(adapter.providerCode()).thenReturn("elevenlabs");
    when(adapter.usesApiKey()).thenReturn(true);
    when(hub.listProviders(any())).thenReturn(List.of(provider));
    when(hub.billingCredential(provider))
        .thenReturn(
            Optional.of(
                new CredentialContext(URI.create("https://example.test"), "secret-key", 10)));
    return new ProviderBillingService(
        hub,
        mock(GoogleCloudBillingSettingsService.class),
        List.of(adapter),
        mock(AdminGuard.class),
        Clock.fixed(Instant.parse("2026-03-07T12:00:00Z"), ZoneOffset.UTC));
  }

  @Test
  void cachesAvailableReportsUntilARefreshIsRequested() {
    ProviderBillingService service = service();
    when(adapter.fetch(any()))
        .thenReturn(ProviderBillingReport.available("USD", null, List.of(), List.of(), null));

    service.report(UUID.randomUUID(), "LAST_7_DAYS", false);
    service.report(UUID.randomUUID(), "LAST_7_DAYS", false);
    verify(adapter, times(1)).fetch(any());

    service.report(UUID.randomUUID(), "LAST_7_DAYS", true);
    verify(adapter, times(2)).fetch(any());
  }

  @Test
  void omitsProvidersWithoutAUsableApiKey() {
    ProviderBillingService service = service();
    when(hub.billingCredential(provider)).thenReturn(Optional.empty());

    assertThat(service.report(UUID.randomUUID(), null, false)).isEmpty();
    verify(adapter, times(0)).fetch(any());
  }

  @Test
  void reportsPermissionFailuresWithoutCachingThem() {
    ProviderBillingService service = service();
    when(adapter.fetch(any()))
        .thenThrow(
            new ProviderCallException(ProviderFailureType.AUTHENTICATION, "Grant billing read"));

    var first = service.report(UUID.randomUUID(), null, false);
    service.report(UUID.randomUUID(), null, false);

    assertThat(first.getFirst().report().status()).isEqualTo(Status.PERMISSION_REQUIRED);
    verify(adapter, times(2)).fetch(any());
  }
}
