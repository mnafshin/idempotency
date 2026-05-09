package info.mnafshin.idempotency.production.filter;

import info.mnafshin.idempotency.production.store.HttpReplayStore;
import info.mnafshin.idempotency.production.store.HttpReplayStore.HttpReplayRecord;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;

/**
 * Hybrid idempotency filter.
 *
 * <h3>Protocol</h3>
 * Clients send an {@code Idempotency-Key} header. The key is scoped per tenant
 * (via {@code X-Tenant-ID}) so two tenants can use the same key without interference.
 *
 * <h3>Behaviour</h3>
 * <ol>
 *   <li>Non-mutating methods (GET, HEAD, OPTIONS) and requests without {@code Idempotency-Key} pass through unchanged.</li>
 *   <li>Header validation (tenant UUID format, key length) returns 400 early.</li>
 *   <li><b>Cache hit + same fingerprint</b>: replays stored response with {@code 200 OK} and {@code Idempotent-Replayed: true}. No business logic runs.</li>
 *   <li><b>Cache hit + different fingerprint</b>: returns {@code 409 Conflict} immediately.</li>
 *   <li><b>Cache miss</b>: acquires a Redis SETNX lock for the key. If the lock is already held
 *       (concurrent first-time request), returns {@code 409 Conflict}.</li>
 *   <li>Business logic runs normally; the completed response is stored in the replay store with TTL, lock is released.</li>
 *   <li>If storing the response fails after business logic ran, the lock is retained (not released)
 *       to prevent clients from retrying a completed side effect.</li>
 * </ol>
 *
 * <h3>Size guard</h3>
 * Responses exceeding {@code idempotency.store.max-response-bytes} (default 10MB) are replaced
 * by a synthetic 409 marker so replay doesn't cause OOM.
 */
@Component
public class IdempotencyFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);

    public static final String REPLAY_HEADER = "Idempotent-Replayed";

    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final String TENANT_ID_HEADER       = "X-Tenant-ID";
    static final String UUID_PATTERN           = "^[0-9a-fA-F-]{36}$";
    static final int    MAX_KEY_LENGTH         = 255;

    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final HttpReplayStore httpReplayStore;
    private final Duration ttl;
    private final Duration lockTtl;
    private final String keyPrefix;
    private final long maxResponseBytes;

    public IdempotencyFilter(
            HttpReplayStore httpReplayStore,
            @Value("${idempotency.store.ttl:PT24H}") Duration ttl,
            @Value("${idempotency.store.lock-ttl:PT30S}") Duration lockTtl,
            @Value("${idempotency.store.key-prefix:order:idempotency:}") String keyPrefix,
            @Value("${idempotency.store.max-response-bytes:10485760}") long maxResponseBytes
    ) {
        this.httpReplayStore  = httpReplayStore;
        this.ttl              = ttl;
        this.lockTtl          = lockTtl;
        this.keyPrefix        = keyPrefix;
        this.maxResponseBytes = maxResponseBytes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !MUTATING_METHODS.contains(request.getMethod())
                || request.getHeader(IDEMPOTENCY_KEY_HEADER) == null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {

        // ---- 1. Validate headers ----
        String tenantId       = request.getHeader(TENANT_ID_HEADER);
        String idempotencyKey = request.getHeader(IDEMPOTENCY_KEY_HEADER);

        if (!isValidTenantId(tenantId)) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "X-Tenant-ID must be a valid UUID");
            return;
        }
        if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST,
                    "Idempotency-Key must be non-empty and at most 255 characters");
            return;
        }

        // ---- 2. Cache request body for downstream re-read + fingerprint ----
        CachedBodyRequestWrapper wrappedRequest = new CachedBodyRequestWrapper(request);
        String requestFingerprint = sha256(wrappedRequest.getCachedBody());
        // cacheKey  — stores the completed HTTP response
        // lockKey   — held SETNX-style during the first request to block concurrent duplicates
        // Namespacing ":lock:" as a prefix segment (not a suffix) keeps Redis key scans clean:
        //   KEYS order:idempotency:*          → all cache entries
        //   KEYS order:idempotency:lock:*     → all in-flight locks
        String cacheKey = keyPrefix + tenantId + ":" + idempotencyKey;
        String lockKey  = keyPrefix + "lock:" + tenantId + ":" + idempotencyKey;

        // ---- 3. Check replay store ----
        HttpReplayRecord existing = httpReplayStore.get(cacheKey);
        if (existing != null) {
            if (!existing.requestFingerprint().equals(requestFingerprint)) {
                writeConflict(response, "Idempotency key '%s' for tenant '%s' was already used with a different payload"
                        .formatted(idempotencyKey, tenantId));
                return;
            }
            // Replay — always 200 (201 is first-creation semantics only)
            response.setStatus(HttpStatus.OK.value());
            if (existing.contentType() != null && !existing.contentType().isBlank()) {
                response.setContentType(existing.contentType());
            }
            response.setHeader(REPLAY_HEADER, "true");
            response.getOutputStream().write(existing.body().getBytes(StandardCharsets.UTF_8));
            log.debug("Replayed idempotency response cacheKey={}", cacheKey);
            return;
        }

        // ---- 4. Acquire lock — block concurrent first requests for the same key ----
        boolean locked = httpReplayStore.acquireLock(lockKey, lockTtl);
        if (!locked) {
            writeConflict(response,
                    "A request with Idempotency-Key '%s' is already in progress. Retry after a moment."
                            .formatted(idempotencyKey));
            log.warn("Blocked concurrent idempotent request cacheKey={}", cacheKey);
            return;
        }

        // ---- 5. First request: run chain, capture response, store ----
        ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
        boolean releaseLock = true;
        try {
            chain.doFilter(wrappedRequest, wrappedResponse);

            int    statusCode   = wrappedResponse.getStatus();
            String body         = new String(wrappedResponse.getContentAsByteArray(), StandardCharsets.UTF_8);
            String contentType  = wrappedResponse.getContentType();

            if (statusCode >= 200 && statusCode < 300) {
                if (body.length() > maxResponseBytes) {
                    log.warn("Response for key={} exceeds max size ({}B > {}B); storing unreplayable marker",
                            cacheKey, body.length(), maxResponseBytes);
                    releaseLock = storeUnreplayableMarker(cacheKey, lockKey, idempotencyKey, tenantId, requestFingerprint);
                } else {
                    HttpReplayRecord record = new HttpReplayRecord(statusCode, contentType, body, requestFingerprint);
                    releaseLock = storeAndLog(cacheKey, lockKey, record);
                }
            }
        } finally {
            if (releaseLock) {
                httpReplayStore.releaseLock(lockKey);
            }            // Always copy body to actual output — even if store failed
            try {
                wrappedResponse.copyBodyToResponse();
            } catch (IOException e) {
                log.error("Failed to copy response body for idempotency-wrapped request", e);
                throw e;
            }
        }
    }

    private boolean storeAndLog(String cacheKey, String lockKey, HttpReplayRecord record) {
        try {
            httpReplayStore.putIfAbsent(cacheKey, record, ttl);
            log.debug("Stored idempotency response cacheKey={} status={}", cacheKey, record.statusCode());
            return true;
        } catch (Exception e) {
            log.error("Idempotency cache write failed for cacheKey={}; retaining lock to prevent duplicate side effects",
                    cacheKey, e);
            httpReplayStore.extendLockTtl(lockKey, ttl);
            return false;
        }
    }

    private boolean storeUnreplayableMarker(String cacheKey, String lockKey, String idempotencyKey, String tenantId, String fingerprint) {
        String markerBody = """
                {"status":409,"title":"Idempotent Response Unavailable",\
                "detail":"The request with Idempotency-Key '%s' for tenant '%s' already completed, \
                but the original response was too large to replay."}"""
                .formatted(idempotencyKey, tenantId);
        HttpReplayRecord marker = new HttpReplayRecord(
                HttpStatus.CONFLICT.value(),
                MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                markerBody,
                fingerprint
        );
        return storeAndLog(cacheKey, lockKey, marker);
    }

    private void writeConflict(HttpServletResponse response, String detail) throws IOException {
        response.setStatus(HttpStatus.CONFLICT.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        String body = """
                {"status":409,"title":"Idempotency Conflict","detail":"%s"}"""
                .formatted(detail);
        response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isValidTenantId(String tenantId) {
        return tenantId != null && tenantId.matches(UUID_PATTERN);
    }

    private String sha256(byte[] input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}

