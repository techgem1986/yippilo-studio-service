package com.yippilo.studio.adapters.messaging;

import org.springframework.amqp.core.DirectExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Shared RabbitMQ topology for every asynchronous job queue. Render jobs ({@code
 * com.yippilo.studio.application.video.port.RenderJobPublisher}) and generation jobs ({@code
 * com.yippilo.studio.application.jobs.port.GenerationJobPublisher}) publish to the same durable
 * direct exchange, so it is declared exactly once here.
 */
@Configuration
public class JobExchangeConfiguration {

  /** Durable direct exchange name shared by the render and generation publisher ports. */
  public static final String EXCHANGE = "yippilo.jobs";

  @Bean
  public DirectExchange jobsExchange() {
    return new DirectExchange(EXCHANGE, true, false);
  }
}
