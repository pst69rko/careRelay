# High-level design (HLD)

CareRelay is a **modular monolith**: one Spring Boot 4.1 service (Java 21), one PostgreSQL 17 database and one React 19 single-page app. Modules are separate Java packages whose boundaries are checked on every build by Spring Modulith and ArchUnit, so a module can later be lifted into its own service without untangling it first ([ADR 0001](adr/0001-modular-monolith.md)).

## 1. Goals and quality attributes

| Priority | Attribute | Scenario that must hold | Mechanism |
|---|---|---|---|
| 1 | Correctness under concurrency | 50 patients press "confirm" on the same slot; exactly one visit exists afterwards | Row locks in a fixed order, `SELECT ... FOR UPDATE`, exclusion constraint on slot time ranges, optimistic `version` columns |
| 2 | Recoverability | The server restarts while an offer is pending; the offer still expires and the next patient is offered on time | Deadlines stored in rows, transactional outbox, idempotent workers that re-read state |
| 3 | Security | A patient cannot read another patient's visit, even by guessing ids | JWT resource server, role rules (`@PreAuthorize`), ownership checks in services that answer 404 |
| 4 | Auditability | Staff can explain why patient B got the offer before patient C | Append-only `decision_event` written in the same transaction as each change; PostgreSQL refuses to change or delete it |
| 5 | Evolvability | Add SMS delivery or a new ranking rule without touching booking | Ports and adapters, Strategy, Chain of Responsibility, module boundaries |
| 6 | Observability | Follow one request from the browser to the database and its background job | `X-Trace-Id` per request, correlation id on audit and outbox rows, Micrometer metrics |

**Constraints.** One developer, roughly 60-80 hours for P0. Free-tier Render hosting: one web service, one managed PostgreSQL, no broker, no Redis. Clinic time zone Asia/Kolkata, all timestamps stored in UTC. Fictional data only.

## 2. System context (C4 level 1)

```mermaid
flowchart LR
    patient(["Patient<br/>books, moves, cancels,<br/>joins the waiting list"])
    doctor(["Doctor<br/>publishes hours,<br/>runs the day's visits"])
    admin(["Hospital administrator<br/>books for patients, bills,<br/>absences, calls, reports"])
    platform(["Platform administrator<br/>approves clinics"])
    visitor(["Anyone<br/>searches, asks to join"])
    wa["WhatsApp Cloud API<br/>(simulated by default)"]
    cr["CareRelay<br/>clinic booking with<br/>cancellation recovery"]
    mail["Email sandbox (P1)<br/>Mailpit locally"]
    patient -- HTTPS --> cr
    doctor -- HTTPS --> cr
    admin -- HTTPS --> cr
    platform -- HTTPS --> cr
    visitor -- HTTPS --> cr
    cr -- "messages, retried from the outbox" --> wa
    wa -- "signed webhook: replies, receipts" --> cr
    wa <--> patient
    cr -. "P1: offer and reminder emails" .-> mail
```

There is no external EHR or payment provider; bills are records only. Patients who only use WhatsApp are reached there ([ADR 0011](adr/0011-whatsapp-port-and-webhook.md)), app patients through a private inbox, and everyone else by a staff phone call (call task). Each channel is an adapter behind the delivery port. The patient app can be switched off as a whole ([ADR 0013](adr/0013-patient-app-switch.md)).

## 3. Containers (C4 level 2)

```mermaid
flowchart TB
    subgraph browser["Browser"]
        spa["React 19 SPA<br/>Vite, TypeScript, MUI, TanStack Query<br/>access token kept in memory"]
    end
    subgraph render["Render web service (one Docker container)"]
        direction TB
        sec["Spring Security filter chain<br/>BearerTokenAuthenticationFilter, CSRF for cookie endpoints"]
        api["REST API /api/v1<br/>controllers, validation, ProblemDetail-style errors"]
        mods["Business modules<br/>identity, directory, availability, booking,<br/>waitlist + recovery, disruption, delivery, reporting"]
        workers["Scheduled workers (same JVM)<br/>OutboxDispatcher, ReservationExpirer,<br/>RecoveryRunner, VacancyCloser, SlotGenerationJob"]
        static["Static SPA files<br/>served by Spring"]
    end
    db[("PostgreSQL 17<br/>business tables, audit log,<br/>outbox jobs, auth sessions")]
    spa -- "HTTPS JSON<br/>Authorization: Bearer JWT" --> sec
    spa -- "refresh cookie<br/>/api/v1/session/*" --> sec
    sec --> api --> mods
    mods -- "JPA + JdbcClient<br/>one transaction per command" --> db
    workers -- "claim jobs<br/>FOR UPDATE SKIP LOCKED" --> db
    workers --> mods
```

| Container | Technology | Responsibility |
|---|---|---|
| SPA | React 19, TypeScript 7, Vite 8, MUI 9, TanStack Query, React Hook Form + Zod | Three role-specific UIs. Never trusted: every rule is enforced again by the API |
| API service | Spring Boot 4.1.3, Java 21, Spring Security 7, Spring Data JPA, JdbcClient | All reads and writes, all business rules, background work |
| Database | PostgreSQL 17 with `btree_gist`, `pgcrypto`; Flyway migrations | Single source of truth, including pending work (outbox) and deadlines |

**Why no message broker.** The outbox table gives at-least-once delivery inside the same database transaction as the business change, which a broker alone cannot. One instance and modest volume do not justify Kafka or RabbitMQ yet ([ADR 0002](adr/0002-postgres-outbox-instead-of-broker.md)).

## 4. Module map

```mermaid
flowchart TB
    subgraph web["Inbound adapters: REST controllers and scheduled jobs"]
    end
    identity["identity<br/>accounts, sign-in, JWT, refresh tokens"]
    directory["directory<br/>specialties, doctors, locations, patients"]
    availability["availability<br/>schedule rules, slot generator, search"]
    booking["booking<br/>holds, confirm, move, cancel,<br/>visit transitions<br/>(only writer of appointments)"]
    waitlist["waitlist + recovery<br/>entries, vacancies, offers,<br/>RecoveryEngine (pure)"]
    disruption["disruption<br/>absences, disruption cases"]
    delivery["delivery<br/>outbox dispatcher, inbox,<br/>call tasks, email adapter"]
    reporting["reporting<br/>clinic metrics, integrity check (read only)"]
    walkin["walkin (P1)<br/>walk-in queue"]
    live["live (P1)<br/>SSE change hints"]
    simulation["simulation (P1)<br/>policy simulator"]
    common["common (open shared kernel)<br/>security, errors, audit, time,<br/>outbox writer, idempotency, inbox writer"]
    demo["demo<br/>seed data, demo clock, reset"]
    onboarding["onboarding<br/>clinic requests, approval,<br/>suspend and resume"]
    discovery["discovery<br/>public search (read only)"]
    patients["patients<br/>patient list, visit history,<br/>booking for a patient"]
    billing["billing<br/>bills and payments"]
    whatsapp["whatsapp<br/>gateway, templates, webhook"]

    web --> identity & directory & availability & booking & waitlist & disruption & reporting
    availability --> directory
    booking --> availability
    waitlist -- "accept offer via BookingService" --> booking
    disruption -- "move / cancel via BookingService" --> booking
    walkin -- "hold + confirm" --> booking
    simulation -- "engine named interface" --> waitlist
    booking -. "VisitCancelled / VisitBooked / VisitMoved / ReservationClosed" .-> waitlist
    booking -. "VisitMoved / ReservationClosed" .-> disruption
    disruption -. "DisruptionCaseGuard port" .-> booking
    waitlist & disruption & booking -. "outbox jobs" .-> delivery
    common -. "LiveHint after commit" .-> live
    demo --> availability
    patients -- "hold + confirm" --> booking
    whatsapp -- "accept or decline an offer" --> waitlist
    whatsapp -. "DeliveryChannel, PatientMessenger ports" .-> common
    identity & directory & availability & booking & waitlist & disruption & delivery & reporting --> common
```

Solid arrows are direct calls to another module's public service. Dotted arrows are domain events: the publisher does not know who listens ([Observer](04-design-patterns.md#observer--domain-events)).

| Module | Status | Owns tables | Public API (what others may call) |
|---|---|---|---|
| `identity` | Built (JWT in this change) | `user_account`, `auth_session`, `refresh_token` | `SignInService`, `AccountService` |
| `directory` | Built | `specialty`, `doctor`, `location`, `patient` | `DirectoryService` |
| `availability` | Built | `schedule_rule`, `rule_break`, `schedule_exception`, `slot` | `ScheduleService`, `SlotSearchService` |
| `booking` | Built | `reservation`, `appointment` | `BookingService`, events, `DisruptionCaseGuard` port |
| `waitlist` | Built | `wait_entry`, `wait_window`, `vacancy`, `offer`, `offer_skip`, `call_task` | `WaitlistService`, `OfferService`, `engine` named interface |
| `disruption` | Built | `absence`, `disruption_case` | `AbsenceService`, `CaseService`, `ProposalService` |
| `delivery` | Built | `outbox_job`, `inbox_item` (rows written via `common`) | `OutboxDispatcher` (workers), inbox and ops endpoints |
| `reporting` | Built | none (reads) | `ReportService`, integrity query |
| `walkin` | Built (P1) | `walk_in` | `WalkInService` |
| `live` | Built (P1) | none | `LiveHub` |
| `simulation` | Built (P1) | `experiment` | `ExperimentService`, `PolicySimulator` |
| `onboarding` | Built | `clinic_request` | None: used through its endpoints |
| `discovery` | Built | none (reads) | None: public search endpoints |
| `patients` | Built | none (rows of `patient` are shared with `directory`) | None: used through its endpoints |
| `billing` | Built | `bill`, `bill_item`, `bill_payment` | None: used through its endpoints |
| `whatsapp` | Built | `whatsapp_message`, `whatsapp_inbound` | Nothing may depend on it (`ArchitectureTest`) |
| `common` | Built | `decision_event` | Everything (open module) |

**Rules enforced by tests**

- No dependency cycles between modules, and no use of another module's internal sub-packages (`ModularityTest`, Spring Modulith).
- `common` depends on no business module (`ArchitectureTest`, ArchUnit).
- Repositories are private to their module; other modules call services (`ArchitectureTest`).
- Only `booking` writes slots, reservations and visits: no class outside booking may use `BookingStore`, `BookingCommand`, `VisitState` or `VisitTransitionService` (`ArchitectureTest`).
- The recovery engine depends on no Spring, SQL, servlet or `common` class (`ArchitectureTest`).
- No business code calls `Instant.now()`; time always comes from the injected `Clock` so tests and the demo clock can move it (`ArchitectureTest`).

## 5. Deployment

```mermaid
flowchart LR
    user(["Browser"]) -- "HTTPS 443" --> edge["Render edge<br/>TLS termination"]
    edge --> app["carerelay web service<br/>Docker: eclipse-temurin 21 JRE<br/>Spring Boot fat jar + SPA build<br/>profile: demo"]
    app -- "JDBC over TLS<br/>HikariCP pool" --> pg[("Render PostgreSQL 17<br/>daily backups")]
    gh["GitHub Actions<br/>test, build image"] -. "deploy on merge to main" .-> app
    secrets["Render env vars<br/>DATABASE_*, JWT_PRIVATE_KEY,<br/>PLATFORM_ADMIN_*, WHATSAPP_*"] -.-> app
```

- **One instance.** Workers run in the web process. Before a second instance: job claims already use `SKIP LOCKED`; set `JWT_PRIVATE_KEY` so every instance signs with the same key; replace the Caffeine session cache with Redis or accept up to 30 seconds of revocation lag.
- **Build.** Multi-stage Dockerfile: Node builds the SPA, Maven builds the jar, a slim JRE image runs it.
- **Config.** Spring profiles: `dev` (Swagger UI on), `demo` (seed data, demo clock), default (production-like). Every setting is a typed `@ConfigurationProperties` record.
- **Health.** `/actuator/health` for Render's health check; other actuator endpoints need a token.

## 6. Cross-cutting concerns

| Concern | Approach | Where |
|---|---|---|
| Authentication | OAuth2 resource server, RS256 JWT access tokens (15 min), rotating opaque refresh tokens (7 days) | `common.security`, `identity` ([03-security.md](03-security.md)) |
| Authorization | URL rules in the filter chain, role rules with `@PreAuthorize`, ownership in services (404, never 403, for someone else's record) | Controllers, services |
| Multi-tenancy | Every row carries `clinic_id`; it comes from the token, never from the request. PostgreSQL row-level security enforces the same rule a second time ([ADR 0010](adr/0010-tenant-row-security.md)) | All queries, `TenantDataSource` |
| Transactions | One `@Transactional` command service per use case; lock order doctor, patient, slot, reservation, visit, offer | Services |
| Idempotency | `Idempotency-Key` header stored in `request_result` with a request hash | Built ([ADR 0007](adr/0007-idempotency-keys.md)) |
| Errors | One `ApiError` JSON shape, stable `ErrorCode` values, field errors for validation | `GlobalExceptionHandler` |
| Time | One injected `Clock`; tests and the demo move it; IST for rules, UTC in storage | `ClockConfig`, `ClinicTime` |
| Audit | `decision_event` row per state change, actor and subject patient kept apart | `DecisionEventWriter` |
| Background work | Outbox rows written with the business change, claimed by workers with leases and retries | Built |
| Observability | `X-Trace-Id` filter, trace id in logs and audit, Actuator, Micrometer counters | `TraceIdFilter` |
| Caching | Spring Cache abstraction, Caffeine in-process; first use: active-session lookups | `CacheConfig` |
