# ADR 0005: Row locks in a fixed order plus database constraints for booking

- Status: Accepted, 2026-12-17

## Context
Fifty people may press "confirm" on the same slot. Cancel, move, offer acceptance and absence can touch the same rows at the same moment. Exactly one valid outcome must win, every time.

## Options
1. **Optimistic locking only** (`@Version`). Good when conflicts are rare; under a burst on one slot most requests fail and retry.
2. **SERIALIZABLE isolation.** Correct, but failures surface as generic serialization errors that need retries everywhere.
3. **Pessimistic row locks (`SELECT ... FOR UPDATE`) in one global order**, short transactions, plus constraints as a last line of defence.

## Decision
Option 3. Lock order: doctor, patient, slots, reservations, visits, offers/vacancies/cases, ids sorted within each group. After locking, re-read the clock and re-check every guard. Constraints repeat the invariants: no overlapping active slots per doctor (exclusion constraint), one active reservation per slot and per patient, one active visit per slot, one pending offer per vacancy. Optimistic `version` columns protect user edits (`If-Match`) where a human may be looking at stale data.

## Consequences
- Deterministic winner and clear error codes (`SLOT_TAKEN`, `HOLD_EXPIRED`).
- Bookings for one doctor serialize on the doctor row; measure lock wait before narrowing it.
- Deadlocks are avoided by the fixed order; any that remain are retried twice with jitter.
