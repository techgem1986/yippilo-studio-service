package com.yippilo.studio.adapters.messaging;

import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Publishes topic, script and media generation job messages as JSON to RabbitMQ. */
public class RabbitGenerationJobPublisher implements GenerationJobPublisher {

  private final RabbitTemplate rabbitTemplate;
  private final JsonMapper json = JsonMapper.builder().build();

  public RabbitGenerationJobPublisher(RabbitTemplate rabbitTemplate) {
    this.rabbitTemplate = rabbitTemplate;
  }

  @Override
  public void publishTopic(TopicMessage message) {
    send(TOPIC_ROUTING_KEY, message);
  }

  @Override
  public void publishScript(ScriptMessage message) {
    send(SCRIPT_ROUTING_KEY, message);
  }

  @Override
  public void publishMedia(MediaMessage message) {
    send(MEDIA_ROUTING_KEY, message);
  }

  private void send(String routingKey, Object message) {
    rabbitTemplate.convertAndSend(EXCHANGE, routingKey, json.writeValueAsString(message));
  }
}
