# ADR 0002: PostgreSQL outbox and in-JVM workers, no message broker

- Status: Accepted, 2026-12-17

## Context
Offers expire, reminders fire, notifications go out, and recovery moves to the next patient. None of this may be lost if the server restarts, and none may happen if the business change rolled back.

## Options
1. **Message broker** (RabbitMQ, Kafka). Publishing after commit can still be lost on a crash between commit and publish (dual write), unless an outbox is added anyway. Extra infrastructure to run.
2. **In-memory timers and `@Async`**. Lost on restart.
3. **Transactional outbox in PostgreSQL** with workers in the same JVM claiming rows via `FOR UPDATE SKIP LOCKED`.

## Decision
Option 3. The business change and its `outbox_job` row commit together. Workers poll every 5 seconds, lease a job for 30 seconds, retry at +15 s and +60 s, then mark it FAILED and alert staff. Handlers are idempotent (`dedupe_key`).

## Consequences
- At-least-once delivery with no extra infrastructure.
- Latency of up to one poll interval (5 s), acceptable for offers measured in minutes.
- If volume grows, a relay can forward outbox rows to a broker without changing the writers (the outbox stays).
