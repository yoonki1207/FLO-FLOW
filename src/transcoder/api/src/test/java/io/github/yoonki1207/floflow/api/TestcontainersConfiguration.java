package io.github.yoonki1207.floflow.api;

import io.github.yoonki1207.floflow.common.IngestQueues;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Starts throwaway MySQL, RabbitMQ, and MinIO containers for tests.
 * {@code @ServiceConnection} points the app at MySQL and RabbitMQ, overriding application.yaml.
 * Spring Boot has no such support for S3, so the MinIO settings are registered by hand.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

    private static final int MINIO_PORT = 9000;
    private static final String MINIO_USER = "test-user";
    private static final String MINIO_PASSWORD = "test-password";

    /**
     * MinIO sends bucket events to RabbitMQ, so the two containers share a network on which
     * MinIO reaches RabbitMQ by the name "rabbitmq". The tests themselves still reach every
     * container through a port mapped to this machine.
     */
    private static final Network NETWORK = Network.newNetwork();

    @Bean
    @ServiceConnection
    MySQLContainer mysqlContainer() {
        return new MySQLContainer(DockerImageName.parse("mysql:8.4"));
    }

    @Bean
    @ServiceConnection
    RabbitMQContainer rabbitContainer() {
        return new RabbitMQContainer(DockerImageName.parse("rabbitmq:4-management"))
                .withNetwork(NETWORK)
                .withNetworkAliases("rabbitmq");
    }

    @Bean
    GenericContainer<?> minioContainer() {
        return new GenericContainer<>(DockerImageName.parse("cgr.dev/chainguard/minio:latest"))
                .withCommand("server", "/data")
                .withNetwork(NETWORK)
                .withEnv("MINIO_ROOT_USER", MINIO_USER)
                .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASSWORD)
                // The place named INGEST that bucket events go to, as in compose.yaml. guest is
                // the account the RabbitMQ container starts with, and 5672 is RabbitMQ's port on
                // the shared network, not a mapped one. MinIO connects when it first has an
                // event to send, so it does not matter which container starts first.
                .withEnv("MINIO_NOTIFY_AMQP_ENABLE_INGEST", "on")
                .withEnv("MINIO_NOTIFY_AMQP_URL_INGEST", "amqp://guest:guest@rabbitmq:5672")
                .withEnv("MINIO_NOTIFY_AMQP_EXCHANGE_INGEST", IngestQueues.BUCKET_EVENTS)
                .withEnv("MINIO_NOTIFY_AMQP_EXCHANGE_TYPE_INGEST", "fanout")
                .withEnv("MINIO_NOTIFY_AMQP_DURABLE_INGEST", "on")
                .withEnv("MINIO_NOTIFY_AMQP_DELIVERY_MODE_INGEST", "2")
                .withExposedPorts(MINIO_PORT)
                .waitingFor(Wait.forHttp("/minio/health/live").forPort(MINIO_PORT));
    }

    @Bean
    DynamicPropertyRegistrar minioProperties(@Qualifier("minioContainer") GenericContainer<?> minio) {
        return registry -> {
            registry.add("storage.s3.endpoint",
                    () -> "http://" + minio.getHost() + ":" + minio.getMappedPort(MINIO_PORT));
            registry.add("storage.s3.access-key", () -> MINIO_USER);
            registry.add("storage.s3.secret-key", () -> MINIO_PASSWORD);
        };
    }

}
