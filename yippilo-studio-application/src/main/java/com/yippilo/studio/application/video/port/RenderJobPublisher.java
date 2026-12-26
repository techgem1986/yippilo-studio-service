package com.yippilo.studio.application.video.port;

import java.util.UUID;

/**
 * Durable queue port for video render work (FR-VID-011/016, T044). The API queues a render job and
 * publishes a {@link RenderMessage}; the worker profile consumes it and executes the FFmpeg
 * pipeline. Queue names are shared constants so adapters and worker consumers agree.
 */
public interface RenderJobPublisher {

  String EXCHANGE = "yippilo.jobs";
  String RENDER_QUEUE = "yippilo.render.jobs";
  String RENDER_ROUTING_KEY = "render";

  /** Message payload identifying the job, render attempt and owning project/workspace. */
  record RenderMessage(UUID jobId, UUID renderId, UUID projectId, UUID workspaceId) {}

  void publish(RenderMessage message);
}
