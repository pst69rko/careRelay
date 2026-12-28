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
| Isolation levels and locking | `READ COMMITTED` + explicit row locks in a fixed order, clock re-read after locks | `BookingStore`, `BookingCommand` | Built |
| Spring Cache abstraction | `@Cacheable` / `@CacheEvict` with Caffeine behind it | `AuthSessions`, `CacheConfig` | Built |
| Bean Validation | Constraints on request records, checked at the controller | `@Valid` on `LoginRequest`, `RegisterRequest` | Built |
| Global exception handling | One JSON error shape for every failure | `GlobalExceptionHandler`, `ApiError` | Built |
| `@Scheduled` jobs | Cron and fixed-delay jobs in the same JVM, switchable off for tests | `SlotGenerationJob`, `OutboxDispatcher`, `ReservationExpirer`, `VacancyCloser`, `Housekeeping` | Built |
| Spring Modulith | Module boundaries verified in a test; generated diagrams | `ModularityTest`, `common/package-info.java` | Built |
| Application events | Synchronous `@EventListener` in the same transaction; `@TransactionalEventListener(AFTER_COMMIT)` for UI hints | `RecoveryListeners`, `CaseService`, `LiveHub` ([ADR 0008](adr/0008-synchronous-domain-events-plus-outbox.md)) | Built |
| AOP | Cross-cutting behaviour around methods (proxies) | Caching, transactions, method security | Built |
| Actuator and Micrometer | Health endpoint, metrics, counters | `/actuator/health`; `carerelay.outbox.jobs` counter in `OutboxDispatcher` | Built |
| OpenAPI | Contract generated from controllers | springdoc, Swagger UI in `dev` | Built |
| Flyway | Versioned, reviewed SQL migrations; additive changes only | `db/migration/V1..V6` | Built |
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
| Multi-tenancy by `clinic_id`, enforced again by row-level security | every query; `TenantDataSource`, V6, V8 ([ADR 0010](adr/0010-tenant-row-security.md)) |
| Webhook signatures (HMAC-SHA256 over raw bytes) | `WebhookController` |
| Hashed one-time links | `OnboardingService` |

## Concurrency and data integrity

| Concept | Where | Status |
|---|---|---|
| Pessimistic locking (`SELECT ... FOR UPDATE`, `NOWAIT`) | Login counters, refresh rotation, every booking write | Built |
| Fixed lock order to avoid deadlocks; bounded deadlock retry with jitter | `BookingCommand` (doctor, patient, slots, reservations, visits) | Built |
| Optimistic locking (`version`, 412 `STALE_VERSION`) | Schedule publish, visit transitions, offers, cases | Built |
| Database constraints as invariants | Exclusion constraint on slot ranges, partial unique indexes | Built (V1) |
| Work queue with `FOR UPDATE SKIP LOCKED` and leases | `OutboxDispatcher.claim` | Built |
| Advisory lock for "same patient typed twice" | `PatientService` | Built |
| Gapless numbers through a row lock | `BillService` | Built |
| Composite foreign keys, so a row links only inside its clinic | V8 ([ADR 0017](adr/0017-rules-kept-by-the-database.md)) | Built |
| Exclusion constraint on a date range: one place per doctor, patient and day | `wait_once_per_doctor_and_day`, V8 | Built |
| Append-only tables through triggers | `keep_forever`, V8 | Built |
| Trigram index for search that forgives typing errors | `SearchService`, V5 | Built |
| Idempotency keys | `IdempotencyGuard`, `request_result` ([ADR 0007](adr/0007-idempotency-keys.md)) | Built |

## Reliability

| Concept | Where | Status |
|---|---|---|
| Transactional outbox, at-least-once delivery, dedupe | `OutboxWriter`, `OutboxDispatcher` | Built |
| Retries with backoff (15 s, 60 s), leases, dead-letter (FAILED + staff alert) | `OutboxDispatcher.fail` | Built |
| Durable deadlines (stored, not timers), checked under lock | `expires_at` on reservations and offers; `ReservationExpirer` | Built |
| Rate limiting | Login lockout; 10 holds per patient per 10 minutes; token bucket per address on public pages | Built |
| Circuit breaker, connect and read timeouts | `CloudApiGateway` | Built |
| Transient or permanent failure decides retry or phone call | `WhatsAppGateway.Result`, `ProviderUnavailableException` | Built |
| Idempotent consumer | `InboundProcessor` | Built |
| Graceful degradation | A message that cannot be sent becomes a call for the clinic | Built |

## Architecture and design

| Concept | Where |
|---|---|
| Modular monolith | [ADR 0001](adr/0001-modular-monolith.md) |
| Hexagonal architecture, SOLID | [02-lld.md](02-lld.md) section 1 |
| Design patterns | [04-design-patterns.md](04-design-patterns.md) |
| Pure functional core (testable rules) | `SlotGenerator`, `RecoveryEngine`, `PolicySimulator` |
| Sealed interfaces, records and pattern matching (Java 21) | `Deadline`, `NextStep`, `Outcome`; `switch` with record patterns in `RecoveryCoordinator` |
| Feature flag, both positions tested | `carerelay.features.patient-app` ([ADR 0013](adr/0013-patient-app-switch.md)) |
| Correlated subquery instead of a loop | `SlotSearchService`: free starts whose neighbours fill the asked length ([ADR 0014](adr/0014-longer-visits-by-joining-times.md)) |
| Partial unique index as a business rule | `offer_one_answer_per_patient` in `V7__hospital.sql` |
| Content sniffing instead of trusting a file name | `FileKind` ([ADR 0016](adr/0016-reports-in-the-database.md)) |
| JSON documents beside relational data | `clinic_request.doctors` (`jsonb`), copied into rows on approval |
| Architecture Decision Records | [adr/](adr/) |

## Testing and operations

| Concept | Where |
|---|---|
| Test pyramid: pure unit tests, Testcontainers integration tests, MockMvc API tests | `RecoveryEngineTest` (D/F/R tables), `PolicySimulatorTest`, `T01`-`T18` |
| Architecture tests | `ArchitectureTest` (ArchUnit), `ModularityTest` (Spring Modulith) |
| Controllable time in tests and demo | `MutableClock` (tests), `OffsetClock` + `/demo/clock` (demo profile) |
| Frontend tests with mocked API | Vitest + MSW |
| CI | GitHub Actions: backend tests, frontend tests, Docker image build |
| Containers | Multi-stage Dockerfile, Docker Compose for local PostgreSQL |
| Contention tests | T03: 100 concurrent holds on one slot, exactly one wins; T04 cancel-vs-move race; failure injection with a DB trigger |
| Tracing | `X-Trace-Id` on every response and error body |

## Frontend

| Concept | Where |
|---|---|
| Server state with TanStack Query (cache, invalidation, retries) | every route; `useAction` invalidates on success |
| Idempotency key per user intent, reused on retry | `api/useAction.ts` |
| Countdown from server time, never the device clock | `recordServerNow`, `useSecondsLeft`, `Countdown` |
| Streaming SSE with `fetch` and auth header, backoff, refresh after reconnect | `live/useLiveUpdates.ts` |
| Access token in memory only; refresh cookie HttpOnly | `api/client.ts` |
| Accessible UI: roles, `aria-live` timers, focus outlines, 44 px targets | `components/ui.tsx`, `Board.tsx` |
