# Engineering concepts used

A study guide: each concept, one line on what it is, and where to see it in CareRelay. "Built" items can be read in the code today.

## Spring

| Concept | What it is | Where | Status |
|---|---|---|---|
| Dependency injection and IoC | Spring creates objects and passes their dependencies in through constructors | Every `@Service`, `@Component` | Built |
| Auto-configuration and starters | Add a starter, get sensible beans; override with your own bean | `pom.xml` starters; our own `JwtDecoder` replaces the default | Built |
| Type-safe configuration | Bind `application.yml` to immutable records with defaults | `CareRelayProperties`, `SecurityProperties` | Built |
| Profiles | Different beans and settings per environment | `dev`, `demo` in `application.yml` | Built |
| Spring Security filter chain | Ordered servlet filters that authenticate and authorise each request | `SecurityConfig` | Built |
| OAuth2 resource server | Accepts bearer JWTs and validates them with a `JwtDecoder` | `SecurityConfig`, `JwtKeyConfig` | Built |
| JWT encode and decode | Nimbus JOSE behind Spring's `JwtEncoder` / `JwtDecoder` | `AccessTokenIssuer`, `JwtKeyConfig` | Built |
| Custom token validators | Extra checks after the signature (audience, revoked session) | `JwtKeyConfig.sessionActive` | Built |
| Method security | `@PreAuthorize("hasRole('ADMIN')")` on controller methods | `ScheduleController`, `DirectoryController` | Built |
| CSRF protection | Double-submit cookie for cookie-authenticated endpoints only | `SecurityConfig` (`csrf.spa()`) | Built |
| Password encoding | Adaptive hashing with algorithm prefix | `PasswordEncoderFactories.createDelegatingPasswordEncoder()` | Built |
| Spring Data JPA | Repositories and entities for simple CRUD | `directory` module | Built |
| JdbcClient | Fluent SQL for locks, range queries and bulk writes | `AccountService`, `RefreshTokens`, `SlotSearchService` | Built |
| `@Transactional` | Declarative transactions; propagation `REQUIRES_NEW`; `noRollbackFor` | `AccountService.authenticate`, `SignInService.refresh` | Built |
| Isolation levels and locking | `READ COMMITTED` + explicit row locks in a fixed order | `FOR UPDATE` in `RefreshTokens`; booking in Week 2 | Built / Week 2 |
| Spring Cache abstraction | `@Cacheable` / `@CacheEvict` with Caffeine behind it | `AuthSessions`, `CacheConfig` | Built |
| Bean Validation | Constraints on request records, checked at the controller | `@Valid` on `LoginRequest`, `RegisterRequest` | Built |
| Global exception handling | One JSON error shape for every failure | `GlobalExceptionHandler`, `ApiError` | Built |
| `@Scheduled` jobs | Cron and fixed-delay jobs in the same JVM | `SlotGenerationJob` (00:15 IST) | Built |
| Spring Modulith | Module boundaries verified in a test; generated diagrams | `ModularityTest`, `common/package-info.java` | Built |
| Application events | `ApplicationEventPublisher` + `@TransactionalEventListener(AFTER_COMMIT)` | Booking to recovery | Week 2-3 |
| AOP | Cross-cutting behaviour around methods (proxies) | Caching, transactions, security today; audit aspect later | Built / later |
| Actuator and Micrometer | Health endpoint, metrics, counters | `/actuator/health`; booking counters | Built / Week 4 |
| OpenAPI | Contract generated from controllers | springdoc, Swagger UI in `dev` | Built |
| Flyway | Versioned, reviewed SQL migrations | `db/migration/V1..V3` | Built |
| Testcontainers | Real PostgreSQL 17 in every integration test | `IntegrationTest` | Built |

## Security

| Concept | Where |
|---|---|
| Stateless authentication with JWT (header, payload, signature) | [03-security.md](03-security.md) section 2 |
| Asymmetric signing (RS256) and JWK Sets | `JwtKeyConfig`, `/.well-known/jwks.json` |
| Access and refresh tokens; rotation; reuse detection | `SignInService`, `TokenLifecycleTest` |
| Revocation for stateless tokens (`sid` + cache) | `AuthSessions` |
| HttpOnly, Secure, SameSite cookies | `SessionController.refreshCookie` |
| CSRF vs XSS trade-offs | [03-security.md](03-security.md) section 5 |
| Brute-force protection, timing-safe login | `AccountService.authenticate` |
| Multi-tenancy by `clinic_id` | every query |

## Concurrency and data integrity

| Concept | Where | Status |
|---|---|---|
| Pessimistic locking (`SELECT ... FOR UPDATE`) | Login counters, refresh rotation; booking | Built / Week 2 |
| Fixed lock order to avoid deadlocks | `LockOrder` (doctor, patient, slot, reservation, visit, offer) | Week 2 |
| Optimistic locking (`version`, `If-Match`) | Schedule publish (`If-Match`), visits | Built / Week 2 |
| Database constraints as invariants | Exclusion constraint on slot ranges, partial unique indexes | Built (V1) |
| Work queue with `FOR UPDATE SKIP LOCKED` | Outbox workers | Week 2 |
| Idempotency keys | `request_result` table | Week 2 |

## Reliability

| Concept | Where | Status |
|---|---|---|
| Transactional outbox, at-least-once delivery | `outbox_job` | Week 2 |
| Retries with backoff, leases, dead-letter (FAILED) | `AbstractJob` | Week 2 |
| Durable deadlines (stored, not timers) | `expires_at` on reservations and offers | Week 2-3 |
| Rate limiting | Login lockout today; Resilience4j for offer replies and search | Built / Week 4 |

## Architecture and design

| Concept | Where |
|---|---|
| Modular monolith | [ADR 0001](adr/0001-modular-monolith.md) |
| Hexagonal architecture, SOLID | [02-lld.md](02-lld.md) section 1 |
| Design patterns | [04-design-patterns.md](04-design-patterns.md) |
| Pure functional core (testable rules) | `SlotGenerator`; `RecoveryEngine` in Week 3 |
| Sealed interfaces and records (Java 21) | `Actor`, DTO records; `NextStep` in Week 3 |
| Architecture Decision Records | [adr/](adr/) |

## Testing and operations

| Concept | Where |
|---|---|
| Test pyramid: pure unit tests, Testcontainers integration tests, MockMvc API tests | `SlotGeneratorTest`, `T01`, `T02`, `TokenLifecycleTest` |
| Architecture tests | `ArchitectureTest` (ArchUnit), `ModularityTest` (Spring Modulith) |
| Controllable time in tests | `MutableClock` |
| Frontend tests with mocked API | Vitest + MSW |
| CI | GitHub Actions: backend tests, frontend tests, Docker image build |
| Containers | Multi-stage Dockerfile, Docker Compose for local PostgreSQL |
| Load and contention tests | k6 (Week 4) |
| Tracing | `X-Trace-Id` today; OpenTelemetry later |
