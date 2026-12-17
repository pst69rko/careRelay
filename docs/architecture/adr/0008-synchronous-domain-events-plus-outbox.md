# ADR 0008: Synchronous domain events inside the transaction, outbox for the slow part

- Status: Accepted, 2026-12-17

## Context
When a visit is cancelled, the waitlist module must open a vacancy and start recovery; when a slot is filled, the vacancy must close; when a case visit is moved, the case must resolve. Booking must not import waitlist or disruption (module rule, and those modules already call booking).

## Options
1. Booking calls the other modules directly. Creates dependency cycles.
2. `@TransactionalEventListener(AFTER_COMMIT)`. The listener runs after commit, in no transaction; if the JVM dies in between, the vacancy is never created. Needs a second transaction and compensations.
3. Plain `@EventListener`: runs synchronously in the publisher's transaction. The listener writes its rows and an outbox job; the slow, retryable work (choose the next candidate, deliver a message) runs later from the outbox.

## Decision
Option 3. Events are Java records in the booking module (`VisitCancelled`, `VisitBooked`, `VisitMoved`, `ReservationClosed`, `SlotsBlocked`) and availability (`CapacityAdded`). Listeners in `waitlist` and `disruption` do only short, local writes. Everything that can fail or wait goes through `OutboxWriter`. The only `AFTER_COMMIT` listener is `LiveHub`, which sends UI hints that must never describe uncommitted data.

## Consequences
- Cancellation, vacancy and "run recovery" job commit atomically: no lost recovery, no phantom vacancy (T06, T08).
- A listener failure rolls back the business write. That is intended: listeners are small and deterministic, and tests cover them.
- Event order inside one transaction is the publish order, which keeps reasoning simple.
