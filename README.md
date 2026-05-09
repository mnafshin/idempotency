# Idempotency Demo (Multi-Module Spring Boot)

This repository now has three runnable submodule projects:

- `idempotency-easy` - key-only idempotency for teaching
- `idempotency-mature` - tenant + key + payload consistency
- `idempotency-production-redis` - production-ready store abstraction with optional Redis

See `docs/idempotency-submodules.md` for the full module guide.

## Run Modules

```bash
./gradlew :idempotency-easy:bootRun
./gradlew :idempotency-mature:bootRun
./gradlew :idempotency-production-redis:bootRun
```

## Test

```bash
./gradlew test
```

## Quick Requests

Easy (port `8081`):

```bash
curl -i -X POST http://localhost:8081/api/orders \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: order-123' \
  -d '{"customerId":"25dfc44e-3ed7-4eb4-b412-6a6df8c6d355","amount":99.99}'
```

Mature (port `8082`):

```bash
curl -i -X POST http://localhost:8082/api/orders \
  -H 'Content-Type: application/json' \
  -H 'X-Tenant-ID: 2b8de313-9c3c-4a15-a9b8-0cd1e34be3da' \
  -H 'Idempotency-Key: order-123' \
  -d '{"customerId":"25dfc44e-3ed7-4eb4-b412-6a6df8c6d355","amount":99.99}'
```

Production (port `8083`):

```bash
curl -i -X POST http://localhost:8083/api/orders \
  -H 'Content-Type: application/json' \
  -H 'X-Tenant-ID: 2b8de313-9c3c-4a15-a9b8-0cd1e34be3da' \
  -H 'Idempotency-Key: order-123' \
  -d '{"customerId":"25dfc44e-3ed7-4eb4-b412-6a6df8c6d355","amount":99.99}'
```

## Redis (Production Module)

```bash
docker run --rm --name idempotency-redis -p 6379:6379 redis:7
```

```bash
./gradlew :idempotency-production-redis:bootRun --args='--idempotency.store.type=redis --spring.data.redis.host=localhost --spring.data.redis.port=6379'
```

