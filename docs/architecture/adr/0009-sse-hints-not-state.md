# ADR 0009: Server-Sent Events carry hints, never state

- Status: Accepted, 2026-12-17

## Context
Reception's board, the call list and a patient's offer page should update when something changes, without a refresh button (P1, BR10). Options: polling, WebSockets, Server-Sent Events.

## Decision
SSE on `GET /api/v1/events`, one stream per signed-in screen, grouped by clinic. After each commit the server sends `event: change` with a topic only (`APPOINTMENT`, `OFFER`, ...). The browser reads the stream with `fetch` (so the bearer token can be sent, which `EventSource` cannot do), maps the topic to TanStack Query keys and re-reads those endpoints. After a reconnect it invalidates every query. Heartbeats every 25 s keep proxies from closing the stream; Spring Security permits the ASYNC dispatch that completes the response.

## Consequences
- The API stays the single source of truth; a lost or duplicated hint costs at most one extra GET (T09).
- No sticky sessions or message broker are needed for one instance; several instances would need a shared fan-out (PostgreSQL `LISTEN/NOTIFY` is the planned next step).
- SSE is one-way; all writes stay normal, idempotent HTTP calls.
