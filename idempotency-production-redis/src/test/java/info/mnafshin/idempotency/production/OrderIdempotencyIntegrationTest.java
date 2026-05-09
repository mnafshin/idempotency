package info.mnafshin.idempotency.production;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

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
 * Full HTTP integration tests for idempotency-production-redis.
 *
 * Uses java.net.http.HttpClient + RANDOM_PORT to exercise the real servlet stack:
 *   - IdempotencyFilter (OncePerRequestFilter)
 *   - ProductionOrderController
 *   - ProductionOrderService
 *   - InMemoryHttpReplayStore + InMemoryIdempotencyRecordStore
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderIdempotencyIntegrationTest {

    @LocalServerPort
    int port;

    HttpClient http;
    ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        http = HttpClient.newHttpClient();
        objectMapper = new ObjectMapper();
    }

    // -------------------------------------------------------------------------
    // Test 1: First call creates the order → 201 CREATED
    // -------------------------------------------------------------------------
    @Test
    void firstCallReturns201WithNewOrder() throws Exception {
        HttpResponse<String> response = post(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                UUID.randomUUID(), "49.99"
        );

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("id").asText()).isNotBlank();
        assertThat(body.get("status").asText()).isEqualTo("pending");
    }

    // -------------------------------------------------------------------------
    // Test 2: Retry with same tenant + key + payload → 200 OK with identical order
    // -------------------------------------------------------------------------
    @Test
    void retryWithSameKeyReturnsSameOrderWith200() throws Exception {
        String tenantId   = UUID.randomUUID().toString();
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        HttpResponse<String> first  = post(tenantId, key, customerId, "19.99");
        HttpResponse<String> second = post(tenantId, key, customerId, "19.99");

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(second.statusCode()).isEqualTo(200);

        JsonNode firstBody  = objectMapper.readTree(first.body());
        JsonNode secondBody = objectMapper.readTree(second.body());
        assertThat(firstBody.get("id").asText()).isEqualTo(secondBody.get("id").asText());
        assertThat(firstBody.get("createdAt").asText()).isEqualTo(secondBody.get("createdAt").asText());
    }

    // -------------------------------------------------------------------------
    // Test 3: Replay body is byte-for-byte identical (proves filter replays, not service)
    // -------------------------------------------------------------------------
    @Test
    void replayBodyIsIdenticalToOriginalResponse() throws Exception {
        String tenantId   = UUID.randomUUID().toString();
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        HttpResponse<String> first  = post(tenantId, key, customerId, "5.00");
        HttpResponse<String> second = post(tenantId, key, customerId, "5.00");

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
    }

    // -------------------------------------------------------------------------
    // Test 4: Retry with same key + tenant + DIFFERENT customerId → 409 Conflict
    // -------------------------------------------------------------------------
    @Test
    void retryWithDifferentBodyReturns409() throws Exception {
        String tenantId = UUID.randomUUID().toString();
        String key      = UUID.randomUUID().toString();

        post(tenantId, key, UUID.randomUUID(), "25.00");
        HttpResponse<String> conflict = post(tenantId, key, UUID.randomUUID(), "25.00");

        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(conflict.body()).contains("different payload");
    }

    // -------------------------------------------------------------------------
    // Test 5: Same idempotency key is isolated per tenant
    // -------------------------------------------------------------------------
    @Test
    void sameIdempotencyKeyIsIsolatedPerTenant() throws Exception {
        String sharedKey  = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        HttpResponse<String> tenantA = post(UUID.randomUUID().toString(), sharedKey, customerId, "30.00");
        HttpResponse<String> tenantB = post(UUID.randomUUID().toString(), sharedKey, customerId, "30.00");

        assertThat(tenantA.statusCode()).isEqualTo(201);
        assertThat(tenantB.statusCode()).isEqualTo(201);

        assertThat(objectMapper.readTree(tenantA.body()).get("id").asText())
                .isNotEqualTo(objectMapper.readTree(tenantB.body()).get("id").asText());
    }

    // -------------------------------------------------------------------------
    // Test 6: Missing Idempotency-Key header → 400
    // -------------------------------------------------------------------------
    @Test
    void missingIdempotencyKeyHeaderReturns400() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .header("Content-Type", "application/json")
                .header("X-Tenant-ID", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(body(UUID.randomUUID(), "10.00")))
                .build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
    }

    // -------------------------------------------------------------------------
    // Test 7: Missing X-Tenant-ID header → 400 (filter detects and rejects)
    // -------------------------------------------------------------------------
    @Test
    void missingTenantIdHeaderReturns400() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(body(UUID.randomUUID(), "10.00")))
                .build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
    }

    // -------------------------------------------------------------------------
    // Test 8: Invalid X-Tenant-ID format → 400 (filter validates UUID pattern)
    // -------------------------------------------------------------------------
    @Test
    void invalidTenantIdFormatReturns400() throws Exception {
        HttpResponse<String> response = post("not-a-valid-uuid", UUID.randomUUID().toString(), UUID.randomUUID(), "5.00");
        assertThat(response.statusCode()).isEqualTo(400);
    }

    // -------------------------------------------------------------------------
    // Test 9: Idempotency-Key over 255 chars → 400 (filter validates length)
    // -------------------------------------------------------------------------
    @Test
    void tooLongIdempotencyKeyReturns400() throws Exception {
        HttpResponse<String> response = post(UUID.randomUUID().toString(), "k".repeat(256), UUID.randomUUID(), "5.00");
        assertThat(response.statusCode()).isEqualTo(400);
    }

    // -------------------------------------------------------------------------
    // Test 10: Negative amount → 400 (bean validation in controller)
    // -------------------------------------------------------------------------
    @Test
    void invalidAmountReturns400() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .header("Content-Type", "application/json")
                .header("X-Tenant-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(
                        """
                        {"customerId":"%s","amount":"-1.00"}
                        """.formatted(UUID.randomUUID()).strip()))
                .build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
    }

    // -------------------------------------------------------------------------
    // Test 11: 20 concurrent requests with the same key → exactly ONE unique order
    //
    // With the SETNX lock in IdempotencyFilter, concurrent first-time requests
    // that cannot acquire the lock will receive 409 (lock contention), which is
    // correct and expected. Threads that succeed (201 or 200 replay) must all
    // return the same order ID. 409 responses have no "id" field and are excluded.
    // -------------------------------------------------------------------------
    @Test
    void concurrentRetriesProduceExactlyOneOrder() throws InterruptedException {
        String tenantId   = UUID.randomUUID().toString();
        String key        = UUID.randomUUID().toString();
        UUID   customerId = UUID.randomUUID();

        int threads = 20;
        CopyOnWriteArrayList<String>  orderIds    = new CopyOnWriteArrayList<>();
        CopyOnWriteArrayList<Integer> statusCodes = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(threads);

        try (var executor = Executors.newFixedThreadPool(threads)) {
            try {
                for (int i = 0; i < threads; i++) {
                    executor.submit(() -> {
                        try {
                            HttpResponse<String> response = post(tenantId, key, customerId, "77.50");
                            statusCodes.add(response.statusCode());
                            // Only 200/201 responses carry an order id
                            if (response.statusCode() == 200 || response.statusCode() == 201) {
                                JsonNode json = objectMapper.readTree(response.body());
                                if (json.has("id")) {
                                    orderIds.add(json.get("id").asText());
                                }
                            }
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        } finally {
                            latch.countDown();
                        }
                    });
                }
                assertThat(latch.await(15, TimeUnit.SECONDS)).isTrue();
            } finally {
                executor.shutdownNow();
            }
        }

        // Every response must be one of: 201 (created), 200 (replayed), 409 (lock contention)
        assertThat(statusCodes).hasSize(threads);
        assertThat(statusCodes).allMatch(s -> s == 200 || s == 201 || s == 409);

        // At least one request must have succeeded
        assertThat(orderIds).isNotEmpty();

        // All successful responses must reference the same single order
        assertThat(orderIds.stream().distinct().count())
                .as("All 2xx responses must return the same order ID")
                .isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // Test 12: GET requests are skipped by the IdempotencyFilter
    //          (proves shouldNotFilter logic works — Spring returns 405, not filter's 400)
    // -------------------------------------------------------------------------
    @Test
    void getRequestsAreNotInterceptedByFilter() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url()))
                .GET()
                .build();

        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(405);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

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
