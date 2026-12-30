package com.yippilo.studio.application.jobs.port;

import java.util.UUID;

/**
 * Durable RabbitMQ port for asynchronous topic, script, and media generation jobs. Queue names are
 * shared constants so publishers and worker consumers always agree.
 */
public interface GenerationJobPublisher {

  String EXCHANGE = "yippilo.jobs";
  String TOPIC_QUEUE = "yippilo.topic.jobs";
  String TOPIC_ROUTING_KEY = "topic";
  String SCRIPT_QUEUE = "yippilo.script.jobs";
  String SCRIPT_ROUTING_KEY = "script";
  String MEDIA_QUEUE = "yippilo.media.jobs";
  String MEDIA_ROUTING_KEY = "media";

  /** Message payload for queued topic ideation jobs. */
  record TopicMessage(
      UUID jobId, UUID workspaceId, UUID actorUserId, UUID seriesId, int count, String requestId) {}

  /** Message payload for queued script generation jobs. */
  record ScriptMessage(
      UUID jobId, UUID workspaceId, UUID actorUserId, UUID topicId, String requestId) {}

  /** Message payload for queued media generation and regeneration jobs. */
  record MediaMessage(
      UUID jobId,
      UUID workspaceId,
      UUID actorUserId,
      String operation,
      UUID seriesId,
      UUID scriptId,
      UUID sceneId,
      UUID sourceAssetId,
      UUID targetAssetId,
      String prompt,
      String text,
      String style,
      String voice,
      String language,
      String aspectRatio,
      Integer width,
      Integer height,
      Integer durationSeconds,
      String idempotencyKey,
      String requestId) {}

  void publishTopic(TopicMessage message);

  void publishScript(ScriptMessage message);

  void publishMedia(MediaMessage message);
}
