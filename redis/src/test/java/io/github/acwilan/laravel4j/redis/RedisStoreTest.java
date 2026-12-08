package io.github.acwilan.laravel4j.redis;

import io.github.acwilan.laravel4j.core.Environment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.GenericContainer;
import redis.clients.jedis.exceptions.JedisConnectionException;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class RedisStoreTest {
    @Test
    void reportsInvalidSettingsWithoutExposingCredentials() {
        // Given
        var environment = new Environment(Map.of("REDIS_URL", "redis://user:secret@localhost/oops"));

        // When / Then
        assertThatThrownBy(() -> RedisStore.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid environment variable REDIS_URL")
                .hasNoCause();
    }

    @Test
    void distinguishesConnectionFailureFromMissingKey() throws Exception {
        // Given
        // Keep the port reserved without accepting or responding to Redis commands.
        try (var socket = new ServerSocket(0);
             var store = RedisStore.from(new Environment(Map.of(
                     "REDIS_URL", "redis://127.0.0.1:" + socket.getLocalPort())))) {

            // When / Then
            assertThatThrownBy(() -> store.get("unknown"))
                    .isInstanceOf(JedisConnectionException.class);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DATABASE_CONTAINER_TESTS", matches = "true")
    void writesReadsExpiresAndDeletesStrings() {
        // Given
        try (var redis = new GenericContainer<>("redis:8.2-alpine").withExposedPorts(6379)) {
            redis.start();
            var environment = new Environment(Map.of(
                    "REDIS_URL", "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379) + "/1"));

            // When
            try (var store = RedisStore.from(environment)) {
                store.set("persistent", "first");
                store.set("expiring", "second", Duration.ofSeconds(2));

                // Then
                assertThat(store.get("persistent")).contains("first");
                assertThat(store.get("expiring")).contains("second");
                await().atMost(Duration.ofSeconds(10))
                        .untilAsserted(() -> assertThat(store.get("expiring")).isEmpty());
                assertThat(store.delete("persistent")).isTrue();
                assertThat(store.get("persistent")).isEmpty();
                assertThat(store.delete("persistent")).isFalse();
            }
        }
    }
}
