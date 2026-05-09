# Idempotency Submodules Guide

This repository is now split into three Spring Boot submodules, each showing one implementation level.

## Modules

- `idempotency-easy`
  - Goal: explain idempotency quickly
  - Header: `Idempotency-Key`
  - Endpoint: `POST /api/orders`
  - Port: `8081`

- `idempotency-mature`
  - Goal: tenant-safe retries with payload consistency checks
  - Headers: `X-Tenant-ID`, `Idempotency-Key`
  - Endpoint: `POST /api/orders`
  - Port: `8082`

- `idempotency-production-redis`
  - Goal: production-grade store abstraction with Redis option
  - Headers: `X-Tenant-ID`, `Idempotency-Key`
  - Endpoint: `POST /api/orders`
  - Port: `8083`
  - Store config: `idempotency.store.type=in-memory|redis`

## Run One Module

```bash
./gradlew :idempotency-easy:bootRun
./gradlew :idempotency-mature:bootRun
./gradlew :idempotency-production-redis:bootRun
```

## Run Tests

```bash
./gradlew test
./gradlew :idempotency-easy:test
./gradlew :idempotency-mature:test
./gradlew :idempotency-production-redis:test
```

## Redis Example (Production Module)

```bash
docker run --rm --name idempotency-redis -p 6379:6379 redis:7
```

```bash
./gradlew :idempotency-production-redis:bootRun --args='--idempotency.store.type=redis --spring.data.redis.host=localhost --spring.data.redis.port=6379'
```

## Why This Layout

- Easy module is minimal and teaching-friendly.
- Mature module introduces tenant-scoped correctness and conflict protection.
- Production module keeps the same semantics while allowing Redis-backed idempotency records.

