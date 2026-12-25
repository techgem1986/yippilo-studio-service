package com.yippilo.studio.boot.config;

import com.yippilo.studio.application.shared.UuidIdGenerator;
import com.yippilo.studio.application.shared.port.IdGenerator;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Core infrastructure beans shared by every runtime role. */
@Configuration
public class CoreConfiguration {

  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  public IdGenerator idGenerator() {
    return new UuidIdGenerator();
  }
}
