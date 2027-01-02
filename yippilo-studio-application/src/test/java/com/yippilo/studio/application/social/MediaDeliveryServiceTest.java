package com.yippilo.studio.application.social;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.social.port.MediaDeliveryPort;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class MediaDeliveryServiceTest {

  private final MediaDeliveryPort port = mock(MediaDeliveryPort.class);
  private final MediaDeliveryService service = new MediaDeliveryService(port, Clock.systemUTC());

  @Test
  void metaVideosAreStagedAndDeletedWhenTheLinkCannotBeFetched() {
    MediaDeliveryPort.DeliveredMedia media = mock(MediaDeliveryPort.DeliveredMedia.class);
    when(port.stage(any(), any(), any())).thenReturn(media);
    when(port.checkReachable(any()))
        .thenReturn(new MediaDeliveryPort.Reachability(false, 403, "HTTP 403"));

    assertThatThrownBy(
            () -> service.deliverReachable("out.mp4", "video/mp4", SocialPlatform.INSTAGRAM))
        .isInstanceOf(ApplicationException.class)
        .hasMessageContaining("HTTP 403");

    verify(port).revoke(media);
    verify(port, never()).deliverInternal(any(), any(), any());
  }
}
