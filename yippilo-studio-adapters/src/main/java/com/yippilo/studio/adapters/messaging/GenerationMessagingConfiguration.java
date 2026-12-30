package com.yippilo.studio.adapters.messaging;

import com.yippilo.studio.application.jobs.port.GenerationJobPublisher;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Durable RabbitMQ topology for asynchronous topic, script and media generation jobs: three durable
 * queues bound to the shared {@link JobExchangeConfiguration#EXCHANGE} direct exchange plus the
 * JSON publisher used by the API role. The worker profile consumes them through {@code
 * GenerationJobConsumer}.
 */
@Configuration
public class GenerationMessagingConfiguration {

  @Bean
  public Queue topicGenerationQueue() {
    return QueueBuilder.durable(GenerationJobPublisher.TOPIC_QUEUE).build();
  }

  @Bean
  public Queue scriptGenerationQueue() {
    return QueueBuilder.durable(GenerationJobPublisher.SCRIPT_QUEUE).build();
  }

  @Bean
  public Queue mediaGenerationQueue() {
    return QueueBuilder.durable(GenerationJobPublisher.MEDIA_QUEUE).build();
  }

  @Bean
  public Binding topicGenerationBinding(
      @Qualifier("topicGenerationQueue") Queue topicGenerationQueue,
      @Qualifier("jobsExchange") DirectExchange jobsExchange) {
    return BindingBuilder.bind(topicGenerationQueue)
        .to(jobsExchange)
        .with(GenerationJobPublisher.TOPIC_ROUTING_KEY);
  }

  @Bean
  public Binding scriptGenerationBinding(
      @Qualifier("scriptGenerationQueue") Queue scriptGenerationQueue,
      @Qualifier("jobsExchange") DirectExchange jobsExchange) {
    return BindingBuilder.bind(scriptGenerationQueue)
        .to(jobsExchange)
        .with(GenerationJobPublisher.SCRIPT_ROUTING_KEY);
  }

  @Bean
  public Binding mediaGenerationBinding(
      @Qualifier("mediaGenerationQueue") Queue mediaGenerationQueue,
      @Qualifier("jobsExchange") DirectExchange jobsExchange) {
    return BindingBuilder.bind(mediaGenerationQueue)
        .to(jobsExchange)
        .with(GenerationJobPublisher.MEDIA_ROUTING_KEY);
  }

  @Bean
  public GenerationJobPublisher generationJobPublisher(RabbitTemplate rabbitTemplate) {
    return new RabbitGenerationJobPublisher(rabbitTemplate);
  }
}
