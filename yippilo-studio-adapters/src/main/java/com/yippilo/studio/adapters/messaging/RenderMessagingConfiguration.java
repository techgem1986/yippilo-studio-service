package com.yippilo.studio.adapters.messaging;

import com.yippilo.studio.application.video.port.RenderJobPublisher;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Durable RabbitMQ topology for render jobs (T044): a direct exchange, a durable render queue and
 * the JSON publisher used by the API role. The worker profile consumes {@code yippilo.render.jobs}.
 */
@Configuration
public class RenderMessagingConfiguration {

  @Bean
  public DirectExchange renderJobsExchange() {
    return new DirectExchange(RenderJobPublisher.EXCHANGE, true, false);
  }

  @Bean
  public Queue renderJobsQueue() {
    return QueueBuilder.durable(RenderJobPublisher.RENDER_QUEUE).build();
  }

  @Bean
  public Binding renderJobsBinding(Queue renderJobsQueue, DirectExchange renderJobsExchange) {
    return BindingBuilder.bind(renderJobsQueue)
        .to(renderJobsExchange)
        .with(RenderJobPublisher.RENDER_ROUTING_KEY);
  }

  @Bean
  public RenderJobPublisher renderJobPublisher(RabbitTemplate rabbitTemplate) {
    return new RabbitRenderJobPublisher(rabbitTemplate);
  }
}
