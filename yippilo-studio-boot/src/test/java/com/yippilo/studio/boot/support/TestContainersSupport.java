package com.yippilo.studio.boot.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Starts the real PostgreSQL, RabbitMQ and SeaweedFS S3 containers used by integration gates. The
 * containers are started once per test JVM; Testcontainers/Ryuk removes them when the JVM exits.
 */
public abstract class TestContainersSupport {

  static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(DockerImageName.parse("postgres:19"));
  static final RabbitMQContainer RABBIT =
      new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.4.2"));
  static final GenericContainer<?> SEAWEEDFS =
      new GenericContainer<>(DockerImageName.parse("chrislusf/seaweedfs:4.59"))
          .withExposedPorts(8333)
          .withCopyFileToContainer(
              MountableFile.forClasspathResource("seaweedfs/s3.json"), "/etc/seaweedfs/s3.json")
          .withCommand(
              "server",
              "-dir=/data",
              "-ip.bind=0.0.0.0",
              "-master.volumeSizeLimitMB=256",
              "-s3",
              "-s3.port=8333",
              "-s3.config=/etc/seaweedfs/s3.json",
              "-filer",
              "-filer.maxMB=64")
          .waitingFor(Wait.forListeningPort().withStartupTimeout(java.time.Duration.ofSeconds(60)));

  static {
    POSTGRES.start();
    RABBIT.start();
    SEAWEEDFS.start();
  }

  protected static String storageEndpoint() {
    return "http://" + SEAWEEDFS.getHost() + ":" + SEAWEEDFS.getMappedPort(8333);
  }

  @DynamicPropertySource
  protected static void containerProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("spring.rabbitmq.host", RABBIT::getHost);
    registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
    registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
    registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
    registry.add("yippilo.storage.endpoint", TestContainersSupport::storageEndpoint);
    registry.add("yippilo.storage.public-endpoint", TestContainersSupport::storageEndpoint);
    registry.add("yippilo.storage.access-key", () -> "yippilo");
    registry.add("yippilo.storage.secret-key", () -> "yippilo-secret");
    registry.add("yippilo.storage.bucket", () -> "yippilo-media");
  }
}
