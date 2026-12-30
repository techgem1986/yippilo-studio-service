package com.yippilo.studio.worker.jobs;

import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.TopicService;
import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import com.yippilo.studio.application.media.MediaGenerationService;
import com.yippilo.studio.worker.concurrency.ConcurrencyLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * RabbitMQ consumer for asynchronous topic, script and media generation jobs. Mirrors {@code
 * RenderJobConsumer}: bounded concurrency, swallows exceptions after recording domain job failure
 * so poison messages never loop endlessly.
 */
@Component
@Profile({"worker", "local", "test"})
public class GenerationJobConsumer {

  private static final Logger log = LoggerFactory.getLogger(GenerationJobConsumer.class);

  private final TopicService topicService;
  private final ScriptService scriptService;
  private final MediaGenerationService mediaGenerationService;
  private final ConcurrencyLimiter concurrencyLimiter;
  private final JsonMapper json = JsonMapper.builder().build();

  public GenerationJobConsumer(
      TopicService topicService,
      ScriptService scriptService,
      MediaGenerationService mediaGenerationService,
      @Qualifier("generationConcurrencyLimiter") ConcurrencyLimiter concurrencyLimiter) {
    this.topicService = topicService;
    this.scriptService = scriptService;
    this.mediaGenerationService = mediaGenerationService;
    this.concurrencyLimiter = concurrencyLimiter;
  }

  @RabbitListener(queues = GenerationJobPublisher.TOPIC_QUEUE)
  public void onTopicMessage(String payload) {
    GenerationJobPublisher.TopicMessage message =
        parse(payload, GenerationJobPublisher.TopicMessage.class, "topic");
    if (message == null || message.jobId() == null || message.seriesId() == null) {
      return;
    }
    runSafe("topic", message.jobId(), () -> topicService.executeQueued(message));
  }

  @RabbitListener(queues = GenerationJobPublisher.SCRIPT_QUEUE)
  public void onScriptMessage(String payload) {
    GenerationJobPublisher.ScriptMessage message =
        parse(payload, GenerationJobPublisher.ScriptMessage.class, "script");
    if (message == null || message.jobId() == null || message.topicId() == null) {
      return;
    }
    runSafe("script", message.jobId(), () -> scriptService.executeQueued(message));
  }

  @RabbitListener(queues = GenerationJobPublisher.MEDIA_QUEUE)
  public void onMediaMessage(String payload) {
    GenerationJobPublisher.MediaMessage message =
        parse(payload, GenerationJobPublisher.MediaMessage.class, "media");
    if (message == null || message.jobId() == null || message.operation() == null) {
      return;
    }
    runSafe("media", message.jobId(), () -> mediaGenerationService.executeQueued(message));
  }

  private <T> T parse(String payload, Class<T> type, String label) {
    if (payload == null || payload.isBlank()) {
      log.warn("Ignoring empty {} generation message", label);
      return null;
    }
    try {
      return json.readValue(payload, type);
    } catch (RuntimeException exception) {
      log.warn("Ignoring malformed {} generation message: {}", label, exception.getMessage());
      return null;
    }
  }

  private void runSafe(String label, Object jobId, Runnable work) {
    try {
      concurrencyLimiter.run(work);
    } catch (RuntimeException exception) {
      log.error("Unexpected error while executing {} generation job {}", label, jobId, exception);
    }
  }
}
