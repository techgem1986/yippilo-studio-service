package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.identity.AdminGuard;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.social.port.MediaDeliveryConfigRepository;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.domain.social.MediaDeliveryConfig;
import com.yippilo.studio.domain.social.MediaDeliveryMode;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Media-delivery contract per platform: providers that fetch the video from a URL we hand them
 * (Facebook/Instagram) need a publicly reachable URL, while providers whose upload pushes the bytes
 * from this service (YouTube) only need a URL the service itself can fetch — the internal storage
 * endpoint — so a local/loopback browser endpoint cannot block a publish.
 */
class MediaDeliveryServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
  private static final UUID USER = UUID.randomUUID();
  private static final String OBJECT_KEY = "users/ws/videos/p/renders/r/output.mp4";

  private MediaDeliveryConfigRepository configRepository;
  private MediaDeliveryPort deliveryPort;
  private MediaDeliveryService service;

  @BeforeEach
  void setUp() {
    configRepository = mock(MediaDeliveryConfigRepository.class);
    deliveryPort = mock(MediaDeliveryPort.class);
    when(configRepository.getOrDefault()).thenReturn(config());
    when(configRepository.upsert(any())).thenAnswer(invocation -> invocation.getArgument(0));
    service =
        new MediaDeliveryService(
            configRepository,
            deliveryPort,
            mock(AdminGuard.class),
            mock(AuditPort.class),
            new TransactionRunner() {
              @Override
              public <T> T inTransaction(Supplier<T> work) {
                return work.get();
              }
            },
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void youtubeUploadsFromTheServiceAndOnlyNeedsAnInternallyFetchableUrl() {
    when(deliveryPort.deliverInternal(any(), any(), any()))
        .thenReturn(media("http://seaweedfs:8333/yippilo-media/" + OBJECT_KEY));
    when(deliveryPort.checkReachable("http://seaweedfs:8333/yippilo-media/" + OBJECT_KEY))
        .thenReturn(new MediaDeliveryPort.Reachability(true, 206, "media URL reachable (206)"));

    MediaDeliveryPort.DeliveredMedia delivered =
        service.deliverReachable(USER, OBJECT_KEY, "video/mp4", SocialPlatform.YOUTUBE);

    assertThat(delivered.url()).startsWith("http://seaweedfs:8333/");
    verify(deliveryPort).deliverInternal(any(), any(), any());
    verify(deliveryPort, never()).deliver(any(), any(), any());
  }

  @Test
  void youtubeReportsNotFetchableWhenTheServiceCannotReadTheRender() {
    when(deliveryPort.deliverInternal(any(), any(), any()))
        .thenReturn(media("http://seaweedfs:8333/yippilo-media/" + OBJECT_KEY));
    when(deliveryPort.checkReachable(any()))
        .thenReturn(new MediaDeliveryPort.Reachability(false, 404, "media URL returned HTTP 404"));

    assertThatThrownBy(
            () -> service.deliverReachable(USER, OBJECT_KEY, "video/mp4", SocialPlatform.YOUTUBE))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("could not be fetched for upload");
  }

  @Test
  void instagramFetchesTheVideoItselfAndNeedsAPubliclyReachableUrl() {
    when(deliveryPort.deliver(any(), any(), any()))
        .thenReturn(media("http://localhost:8333/yippilo-media/" + OBJECT_KEY));
    when(deliveryPort.checkReachable(any()))
        .thenReturn(
            new MediaDeliveryPort.Reachability(
                false, 0, "The social provider could not be reached."));

    assertThatThrownBy(
            () -> service.deliverReachable(USER, OBJECT_KEY, "video/mp4", SocialPlatform.INSTAGRAM))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("INSTAGRAM fetches the video from a public URL")
        .hasMessageContaining("Configure the media-delivery mode before publishing");
    verify(deliveryPort, org.mockito.Mockito.atLeastOnce()).deliver(any(), any(), any());
    verify(deliveryPort, never()).deliverInternal(any(), any(), any());
  }

  @Test
  void instagramPublishesWhenTheDeliveredUrlIsReachable() {
    when(deliveryPort.deliver(any(), any(), any()))
        .thenReturn(media("https://cdn.example.com/yippilo-media/" + OBJECT_KEY));
    when(deliveryPort.checkReachable(any()))
        .thenReturn(new MediaDeliveryPort.Reachability(true, 206, "media URL reachable (206)"));

    MediaDeliveryPort.DeliveredMedia delivered =
        service.deliverReachable(USER, OBJECT_KEY, "video/mp4", SocialPlatform.INSTAGRAM);

    assertThat(delivered.url()).startsWith("https://cdn.example.com/");
  }

  @Test
  void instagramFallsBackToTheStudioRelayWhenTheStorageUrlIsNotPublic() {
    // The configured storage endpoint is a loopback address: the primary URL cannot be fetched.
    when(deliveryPort.deliver(
            org.mockito.ArgumentMatchers.argThat(
                c -> c != null && c.mode() != MediaDeliveryMode.HOSTED_RELAY),
            any(),
            any()))
        .thenReturn(media("http://localhost:8333/yippilo-media/" + OBJECT_KEY));
    when(deliveryPort.deliver(
            org.mockito.ArgumentMatchers.argThat(
                c -> c != null && c.mode() == MediaDeliveryMode.HOSTED_RELAY),
            any(),
            any()))
        .thenReturn(media("https://studio.example.com/api/v1/public/media/signed-token"));
    when(deliveryPort.checkReachable("http://localhost:8333/yippilo-media/" + OBJECT_KEY))
        .thenReturn(
            new MediaDeliveryPort.Reachability(
                false, 0, "The social provider could not be reached."));
    when(deliveryPort.checkReachable("https://studio.example.com/api/v1/public/media/signed-token"))
        .thenReturn(new MediaDeliveryPort.Reachability(true, 206, "media URL reachable (206)"));

    MediaDeliveryPort.DeliveredMedia delivered =
        service.deliverReachable(USER, OBJECT_KEY, "video/mp4", SocialPlatform.INSTAGRAM);

    assertThat(delivered.url())
        .isEqualTo("https://studio.example.com/api/v1/public/media/signed-token");
  }

  private static MediaDeliveryPort.DeliveredMedia media(String url) {
    return new MediaDeliveryPort.DeliveredMedia(
        url, "TEMPORARY_SIGNED_HOSTING", NOW.plusSeconds(900), null, OBJECT_KEY);
  }

  private static MediaDeliveryConfig config() {
    return new MediaDeliveryConfig(
        MediaDeliveryMode.TEMPORARY_SIGNED_HOSTING, null, 900, null, NOW);
  }
}
