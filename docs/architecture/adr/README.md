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
