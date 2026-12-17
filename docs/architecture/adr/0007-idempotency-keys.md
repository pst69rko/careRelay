# ADR 0007: Idempotency keys stored in the same transaction as the write

- Status: Accepted, 2026-12-17

## Context
Phones drop connections. A patient who taps "Confirm" and sees a spinner will tap again; a browser may retry by itself. Without protection, a retry can create a second hold, a second booking, or reply to an offer twice. Spec 15.3 asks for "same key and payload returns the original status and body; different payload returns 409 KEY_REUSED", kept for 24 hours.

## Options
1. Client-side "disable the button" only. Cheap, but does nothing for network retries.
2. Cache responses in memory (Caffeine) by key. Lost on restart, and not atomic with the database write: a crash between write and cache leaves a booked visit with no replay record.
3. A `request_result` row inserted **in the same transaction** as the business write, with a unique key (actor, command, key).

## Decision
Option 3. `IdempotencyGuard` owns the transaction (`TransactionTemplate`), inserts the request row first (a concurrent duplicate waits on the unique index, then sees 409 `REQUEST_IN_PROGRESS` or the stored answer), runs the command, and stores the status and JSON body before commit. Command services are `Propagation.MANDATORY`, so they cannot accidentally run outside the guard. The key is required (400 without it) on holds, confirm, cancel, offer reply, absences, proposal reply and walk-in assignment. Housekeeping deletes rows older than 24 hours. The frontend `useAction` hook keeps one key per user intent and reuses it on retry.

## Consequences
- A retried confirm returns the same visit id; T03 proves "confirm twice with one key: one visit".
- Exactly-once effect for the client, with at-least-once delivery underneath.
- One extra insert per write, and replayed responses are snapshots (they do not reflect later changes, by design).
