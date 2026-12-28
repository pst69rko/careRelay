# Architecture Decision Records

An ADR records one significant decision: the context, the options considered, what was chosen and what it costs. They are never edited after acceptance; a later ADR supersedes an earlier one.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-modular-monolith.md) | Modular monolith, not microservices | Accepted |
| [0002](0002-postgres-outbox-instead-of-broker.md) | PostgreSQL outbox and in-JVM workers, no message broker | Accepted |
| [0003](0003-jwt-access-and-refresh-tokens.md) | JWT access tokens and rotating refresh tokens replace server sessions | Accepted (supersedes spec A-27) |
| [0004](0004-spring-modulith-boundaries.md) | Verify module boundaries with Spring Modulith and ArchUnit | Accepted |
| [0005](0005-pessimistic-locking-for-booking.md) | Row locks in a fixed order plus database constraints for booking | Accepted |
| [0006](0006-pure-recovery-engine.md) | Recovery rules as a pure engine with pluggable strategies | Accepted |
| [0007](0007-idempotency-keys.md) | Idempotency keys stored in the same transaction as the write | Accepted |
| [0008](0008-synchronous-domain-events-plus-outbox.md) | Synchronous domain events in the transaction; outbox for slow work | Accepted |
| [0009](0009-sse-hints-not-state.md) | Server-Sent Events carry hints, never state | Accepted |
| [0010](0010-tenant-row-security.md) | PostgreSQL row-level security as a second lock between clinics | Accepted |
| [0011](0011-whatsapp-port-and-webhook.md) | WhatsApp behind a port, sent from the outbox, answered through a signed webhook | Accepted |
| [0012](0012-clinic-onboarding-and-platform-admin.md) | Clinics join by request; a platform administrator approves | Accepted |
| [0013](0013-patient-app-switch.md) | The patient app is one switch, not a branch of code | Accepted |
| [0014](0014-longer-visits-by-joining-times.md) | A longer visit joins neighbouring times | Accepted |
| [0015](0015-administrator-chooses-who-is-asked.md) | The administrator chooses who is asked about a cancelled time | Accepted |
| [0016](0016-reports-in-the-database.md) | Visit reports are stored in PostgreSQL | Accepted |
| [0017](0017-rules-kept-by-the-database.md) | Rules kept by the database: same clinic, one place per list and day, nothing deleted | Accepted (extends 0010) |
