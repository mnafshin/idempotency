package info.mnafshin.idempotency.production;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests backed by a real Redis container via Testcontainers.
 * Active only when idempotency.store.type=redis.
 *
 * These tests verify:
 *   - RedisHttpReplayStore persistence and TTL semantics
 *   - SETNX lock behaviour for concurrent request blocking
 *   - Replay with Idempotent-Replayed header
 */
@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "idempotency.store.type=redis",
                "idempotency.store.lock-ttl=PT5S"
        }
)
class OrderIdempotencyRedisIntegrationTest {

    @Container
    static GenericContainer<?> redis =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @LocalServerPort
    int port;

    HttpClient http;
    ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        http = HttpClient.newHttpClient();
        objectMapper = new ObjectMapper();
    }

    @Test
    void firstCallReturns201() throws Exception {
        HttpResponse<String> response = post(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                UUID.randomUUID(), "12.50"
        );
        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("id").asText()).isNotBlank();
    }

    @Test
    void retryReturns200WithReplayHeader() throws Exception {
        String tenantId   = UUID.randomUUID().toString();
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        HttpResponse<String> first  = post(tenantId, key, customerId, "80.00");
        HttpResponse<String> second = post(tenantId, key, customerId, "80.00");

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.headers().firstValue("Idempotent-Replayed"))
                .hasValue("true");
        assertThat(second.body()).isEqualTo(first.body());
    }

    @Test
    void replayPreservesOrderIdAndCreatedAt() throws Exception {
        String tenantId   = UUID.randomUUID().toString();
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        HttpResponse<String> first  = post(tenantId, key, customerId, "33.00");
        HttpResponse<String> second = post(tenantId, key, customerId, "33.00");

        JsonNode f = objectMapper.readTree(first.body());
        JsonNode s = objectMapper.readTree(second.body());

        assertThat(f.get("id").asText()).isEqualTo(s.get("id").asText());
        assertThat(f.get("createdAt").asText()).isEqualTo(s.get("createdAt").asText());
    }

    @Test
    void differentPayloadSameKeyReturns409() throws Exception {
        String tenantId = UUID.randomUUID().toString();
        String key      = UUID.randomUUID().toString();

        post(tenantId, key, UUID.randomUUID(), "9.99");
        HttpResponse<String> second = post(tenantId, key, UUID.randomUUID(), "9.99");

        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(second.body()).contains("different payload");
    }

    @Test
    void sameKeyDifferentTenantsAreIsolated() throws Exception {
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        HttpResponse<String> a = post(UUID.randomUUID().toString(), key, customerId, "55.00");
        HttpResponse<String> b = post(UUID.randomUUID().toString(), key, customerId, "55.00");

        assertThat(a.statusCode()).isEqualTo(201);
        assertThat(b.statusCode()).isEqualTo(201);
        assertThat(objectMapper.readTree(a.body()).get("id").asText())
                .isNotEqualTo(objectMapper.readTree(b.body()).get("id").asText());
    }

    @Test
    void concurrentRequestsBlockedByRedisLock() throws InterruptedException {
        String tenantId   = UUID.randomUUID().toString();
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        int threads = 10;
        CopyOnWriteArrayList<Integer> statusCodes = new CopyOnWriteArrayList<>();
        CopyOnWriteArrayList<String> orderIds    = new CopyOnWriteArrayList<>();
        CountDownLatch latch    = new CountDownLatch(threads);
        var            executor = Executors.newFixedThreadPool(threads);

        try {
            for (int i = 0; i < threads; i++) {
                executor.submit(() -> {
                    try {
                        HttpResponse<String> response = post(tenantId, key, customerId, "99.00");
                        statusCodes.add(response.statusCode());
                        JsonNode json = objectMapper.readTree(response.body());
                        if (json.has("id")) {
                            orderIds.add(json.get("id").asText());
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    } finally {
                        latch.countDown();
                    }
                });
            }
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }

        // Responses: 201 (created), 200 (replayed), or 409 (lock contention)
        assertThat(statusCodes).allMatch(s -> s == 200 || s == 201 || s == 409);

        // All successful responses point to same order
        assertThat(orderIds.stream().distinct().count()).isEqualTo(1);
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .header("Content-Type", "application/json")
                .header("X-Tenant-ID", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(body(UUID.randomUUID(), "1.00")))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
    }

    @Test
    void missingTenantIdReturns400() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(body(UUID.randomUUID(), "1.00")))
                .build();
        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
    }

    // Helpers

    private HttpResponse<String> post(String tenantId, String idempotencyKey, UUID customerId, String amount)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .header("Content-Type", "application/json")
                .header("X-Tenant-ID", tenantId)
                .header("Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(body(customerId, amount)))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String body(UUID customerId, String amount) {
        return """
                {"customerId":"%s","amount":%s}
                """.formatted(customerId, amount).strip();
    }

    private String url() {
        return "http://localhost:" + port + "/api/orders";
    }
}