package com.yippilo.studio;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Single executable for both runtime roles. Profiles select the role:
 *
 * <ul>
 *   <li>{@code api} — HTTP API only;
 *   <li>{@code worker} — non-web worker (RabbitMQ consumers and scheduler);
 *   <li>{@code local} — API + worker in one process for single-host development;
 *   <li>{@code test} — integration-test profile.
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class YippiloStudioApplication {

  public static void main(String[] args) {
    SpringApplication.run(YippiloStudioApplication.class, args);
  }
}
