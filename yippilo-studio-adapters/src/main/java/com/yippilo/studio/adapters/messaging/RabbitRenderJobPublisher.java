package com.yippilo.studio.adapters.messaging;

import com.yippilo.studio.application.video.port.RenderJobPublisher;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Publishes render job messages as durable JSON payloads on the render routing key. */
public class RabbitRenderJobPublisher implements RenderJobPublisher {

  private final RabbitTemplate rabbitTemplate;
  private final JsonMapper json = JsonMapper.builder().build();

  public RabbitRenderJobPublisher(RabbitTemplate rabbitTemplate) {
    this.rabbitTemplate = rabbitTemplate;
  }

  @Override
  public void publish(RenderMessage message) {
    if (message == null) {
      throw new IllegalArgumentException("Render message is required.");
    }
    String payload = json.writeValueAsString(message);
    rabbitTemplate.convertAndSend(
        RenderJobPublisher.EXCHANGE, RenderJobPublisher.RENDER_ROUTING_KEY, payload);
  }
}
