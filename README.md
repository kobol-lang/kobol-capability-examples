<p align="center">
  <img src="https://raw.githubusercontent.com/kobol-lang/kobol/main/assets/logo.svg" alt="Kobol" width="120">
</p>

<h1 align="center">Kobol Capability Examples</h1>

Runnable reference applications for the enterprise capability plan. Each
application uses published `org.kobol-lang.*` artifacts, not project sources, so it
proves the released contracts and adapters work together.

## First slice: order service

The `order-service` module implements the plan's first end-to-end slice without
Spring:

The `compact-crypto` module separately proves that the named-key `PROTECT` and
`OPEN` facade compiles with Kobol Compact Java 8 and runs on Java 8 and 17.

```text
POST /orders
  -> CORS policy + optional JWT bearer auth/scope guard
  -> field validation
  -> resilience timeout around service call
  -> JdbcTransactionManager (one explicit transaction owner)
  -> order row + transactional outbox row
  -> JdbcOutboxRelay
  -> RabbitMQ exchange
  -> InboxMessageHandler + JdbcInboxStore
  -> processed_orders projection + inbox row
  -> OpenTelemetry spans with correlation id
```

The transaction owner is the JDBC adapter rather than the Hibernate adapter.
The slice needs one explicit owner; JDBC keeps the example small while the JPA
adapter remains available for aggregate CRUD.

The application has one production path:

- Java starts the process, hosts the HTTP endpoint, and maps Java runtime
  exceptions for the HTTP contract.
- Kobol owns validation, total calculation, atomic order insert, outbox append,
  adapter construction, and capability orchestration.
- Kobol calls `kobol-crypto-pqc-bc` through typed native crypto expressions for a hybrid
  X25519 + ML-KEM-768 authenticated envelope example. The high-level path uses
  named keys and `REQUIRE-HYBRID`; Kobol does not receive key material.
  Rotation keeps old envelopes readable and records no secret in audit events.
- Standard and Compact examples prove `CLASSICAL` and `HYBRID-PQC` native
  routes, managed file key storage, and automatic sensitive field protection.
- Examples prove ML-KEM `PQC-ONLY`, ECDSA+ML-DSA document signing, managed key
  reopen, rotation semantics, and wrong-document verification failure.
- Capability vendor adapters stay in `kobol-data-pool`, `kobol-data-jdbc`, and
  `kobol-data-rabbitmq`. Each library owns its plain-language facade.
- Gradle resolves the Java dependency graph once and gives the same jars to
  Java and Kobol compilation.
- Java Testcontainers exercises the compiled Kobol path end to end.

### Layout

| Path | Purpose |
|---|---|
| `OrderApplication` | Wiring, lifecycle, and shutdown order |
| `OrderService` | Validation, business insert, and outbox append in one transaction |
| `OrderEventConsumer` | Idempotent projection work inside the inbox transaction |
| `OrderHttpApi` | JDK `HttpServer` routes + CORS, optional JWT scope guard, resilience timeout, `/openapi.json` |
| `OrderApiDocumentation` | `EndpointCatalog` + `SwaggerOpenApiGenerator` metadata for the slice |
| `OrderRepository` | JDBC statements for `orders` and `processed_orders` |
| `db/migration/V1__orders.sql` | Flyway schema for the business table, outbox, and inbox |
| `order-service/kobol/src/main` | Native Kobol business, adapter, and capability procedures |
| `order-service/kobol/src/test` | Kobol `TEST` blocks for production procedures |

### Build

The build targets Java 21 and fails on lint warnings. Release builds resolve
all `org.kobol-lang.*` artifacts at `0.1.7` from Maven Central, without sibling
builds or Maven Local. Pre-release local integration can opt into Maven Local with
`KOBOL_USE_MAVEN_LOCAL=true`:

```text
./gradlew :order-service:build
./gradlew :compact-crypto:check
```

### Run

The application needs PostgreSQL and RabbitMQ. All configuration comes from
environment variables:

```text
KOBOL_DB_URL=jdbc:postgresql://localhost:5432/orders
KOBOL_DB_USER=orders
KOBOL_DB_PASSWORD=orders
KOBOL_AMQP_URI=amqp://guest:guest@localhost:5672/%2f
KOBOL_HTTP_PORT=8080

# Optional API security (all 3 required to enable JWT guard)
KOBOL_JWT_ISSUER=https://issuer.example
KOBOL_JWT_AUDIENCE=orders-api
KOBOL_JWKS_JSON={"keys":[...]}   # or provide JWKS JSON from your IdP

# Optional CORS (omit for local wildcard dev policy)
KOBOL_CORS_ORIGIN=https://app.example.test
```

When JWT settings are present, `POST /orders` requires `orders:write` and
`GET /orders/{id}` requires `orders:read`. `/health` and `/openapi.json` stay
public.

```text
./gradlew :order-service:run
```

Flyway applies the schema at startup. The outbox relay and the RabbitMQ
consumer start with the application.

```text
curl -i -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: demo-correlation-1" \
  -d '{"customerId":"customer-1","sku":"SKU-1","quantity":2,"unitPriceCents":1250}'
```

The response is `201 Created` with an `Order` body and the correlation id. The
order row, the outbox row, the published event, and the projection all carry the
same logical operation.

### Tests

```text
./gradlew :order-service:test
```

Tests fall into two groups:

- `OrderValidationTest` and `OrderTransactionTest` run without Docker. They
  cover field validation, commit of the order and outbox rows, rollback when the
  outbox append fails, correlation scope cleanup, and span status.
- `OrderSliceIntegrationTest` starts PostgreSQL 17 and RabbitMQ 4.4.1 with
  Testcontainers 2.0.5. It proves the full slice on real infrastructure:
  request to HTTP, order and outbox commit, relay delivery, idempotent
  projection, duplicate delivery, and retryable failure rollback.

`@Testcontainers(disabledWithoutDocker = true)` skips the integration class
when Docker is unavailable. A green run without Docker is not acceptance
evidence for the messaging path.

Verify the Kobol-first path separately:

```text
cd order-service
.\verify-kobol.ps1
```

This command resolves adapter jars, builds the Kobol modules, and runs
`OrderBusinessTests.kbl`.
It passes only when Kobol can call exported production procedures, calculate
the order total, and catch `KobolValidationError` failures.

### What the slice proves

| Plan stop condition | Evidence |
|---|---|
| One explicit transaction owner | `OrderService` owns one `TransactionRuntime.execute` call; no ambient transaction or thread-local connection |
| Failure tests prove rollback and retry | `OrderTransactionTest.rollsBackOrderWhenOutboxAppendFails`; `OrderSliceIntegrationTest.outboxFailureRollsBackTheOrder`; `retryableFailureRollsBackAndRedeliverySucceeds` |
| Duplicate events do not duplicate work | `OrderSliceIntegrationTest.duplicateDeliveryRunsProjectionOnce` asserts one projection and one inbox row after two deliveries |
| Business rules execute as Kobol | `OrderBusiness.kbl` owns validation, overflow protection, and total calculation |
| Atomic persistence executes as Kobol | `OrderCapabilities.kbl` captures values safely and performs the insert plus outbox append inside `TRANSACTION` |
| Adapter construction executes as Kobol | `AdapterFactory.kbl` calls module-owned plain-language facades for pool, JDBC, and RabbitMQ |
| Capability verbs lower to JVM code | `OrderCapabilities.kbl` compiles `WITH OPERATION`, `RECORD METRIC`, `TRANSACTION`, and `PUBLISH` |
| Runs without Spring | No Spring dependency; JDK HTTP server, JDK service wiring, Flyway and Jackson only |
| Independent module release gates | Core, crypto, data, observe, API, and resilience use explicit compatible release lines |
| Hybrid encryption uses simple Kobol interop | `AdapterFactory.kbl` calls `KobolHybridPqc`; no raw provider or byte-array type enters Kobol |

### Limits

- This is one process and one slice, not a production deployment.
- The logging span exporter prints traces to standard output. A real backend
  needs an exporter and sampling policy.
- Correlation is thread-confined. The HTTP, relay, and consumer paths propagate
  it explicitly; arbitrary executor hops are not wrapped.
- The RabbitMQ consumer provides at-least-once delivery. Exactly-once effects
  come from the inbox, not the broker.
- No Drools, Kafka, Camel, DMN, distributed batch, or gRPC. The plan explicitly
  excludes them from this slice.
