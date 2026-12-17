# ADR 0001: Modular monolith, not microservices

- Status: Accepted, 2026-12-17

## Context
Booking a slot, closing the old visit, consuming an offer and queueing a notification must succeed or fail together. One developer builds and runs the system on a free hosting tier.

## Options
1. **Microservices** (booking, recovery, notification as separate services). Independent deploys and scaling, but cross-service transactions need sagas and compensation, plus a broker, service discovery and distributed tracing from day one.
2. **Layered monolith** (controllers, services, repositories for everything). Simple, but nothing stops booking code reaching into recovery tables, and the code becomes hard to split later.
3. **Modular monolith**: one deployable, modules as packages with enforced boundaries.

## Decision
Option 3. Each business capability is a top-level package with a small public API; boundaries are verified by tests ([ADR 0004](0004-spring-modulith-boundaries.md)). Modules talk through public services and domain events.

## Consequences
- One ACID transaction covers a whole booking; no sagas.
- One process to deploy, monitor and debug.
- All modules scale together. Acceptable for one clinic; the boundaries let a module become a service later (events become broker messages, service calls become HTTP).
