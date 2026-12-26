package com.yippilo.studio.worker.video;

import com.yippilo.studio.application.video.VideoRenderExecutor;
import com.yippilo.studio.application.video.port.RenderJobPublisher;
import com.yippilo.studio.worker.concurrency.ConcurrencyLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * RabbitMQ consumer for durable render jobs (T044). The API publishes {@code RenderMessage} JSON on
 * the render queue; this consumer executes the FFmpeg pipeline on the worker role (or the
 * single-process local profile), bounded by the shared render concurrency limiter. Delivery is
 * acknowledged after execution (success or recorded failure) so a poison message cannot loop; a
 * crash mid-render leaves the job RUNNING for startup recovery/reconciliation.
 */
@Component
@Profile({"worker", "local", "test"})
public class RenderJobConsumer {

  private static final Logger log = LoggerFactory.getLogger(RenderJobConsumer.class);

  private final VideoRenderExecutor renderExecutor;
  private final ConcurrencyLimiter concurrencyLimiter;
  private final JsonMapper json = JsonMapper.builder().build();

  public RenderJobConsumer(
      VideoRenderExecutor renderExecutor,
      @Qualifier("renderConcurrencyLimiter") ConcurrencyLimiter concurrencyLimiter) {
    this.renderExecutor = renderExecutor;
    this.concurrencyLimiter = concurrencyLimiter;
  }

  /** Handles one render message; never throws so the broker does not requeue endlessly. */
  @RabbitListener(queues = RenderJobPublisher.RENDER_QUEUE)
  public void onRenderMessage(String payload) {
    if (payload == null || payload.isBlank()) {
      log.warn("Ignoring empty render job message");
      return;
    }
    RenderJobPublisher.RenderMessage message;
    try {
      message = json.readValue(payload, RenderJobPublisher.RenderMessage.class);
    } catch (RuntimeException exception) {
      log.warn("Ignoring malformed render job message: {}", exception.getMessage());
      return;
    }
    if (message.jobId() == null
        || message.renderId() == null
        || message.projectId() == null
        || message.workspaceId() == null) {
      log.warn("Ignoring render job message with missing identifiers");
      return;
    }
    try {
      concurrencyLimiter.run(() ->
          renderExecutor.execute(
              message.jobId(), message.renderId(), message.projectId(), message.workspaceId()));
    } catch (RuntimeException exception) {
      log.error(
          "Unexpected error while executing render {} for job {}",
          message.renderId(),
          message.jobId(),
          exception);
    }
  }
}
