# Design patterns

Each pattern below is used because a CareRelay feature needs it, not for its own sake. Every row is in the code today; the class names are real and clickable in an IDE.

| Pattern | Kind | Feature that needs it | Class(es) |
|---|---|---|---|
| [Facade](#facade) | Structural | One call for the whole sign-in flow | `SignInService` |
| [Adapter](#adapter) | Structural | JWT to `Actor`; inbox and sandbox email behind one delivery interface | `ActorJwtConverter`, `InboxChannel`, `SandboxEmailChannel` |
| [Ports and adapters](#ports-and-adapters-hexagonal) | Architectural | Keep lower modules free of higher ones | `SessionRevocationCheck`, `DisruptionCaseGuard` |
| [Builder](#builder) | Creational | Assemble JWT claims and cookies step by step | `JwtClaimsSet.builder()`, `ResponseCookie.from()` |
| [Proxy](#proxy) | Structural | Caching, transactions and security without touching business code | Spring AOP proxies for `@Cacheable`, `@Transactional`, `@PreAuthorize` |
| [Template Method](#template-method) | Behavioural | Every booking write: discover, lock, re-read clock, guard, apply | `BookingCommand` |
| [Chain of Responsibility](#chain-of-responsibility) | Behavioural | Security filters; the 11 waitlist eligibility checks | `SecurityFilterChain`; `EligibilityRule.CHAIN` |
| [Strategy](#strategy) | Behavioural | Swap recovery numbers per policy; pick a job handler by event type | `RecoveryPolicy`, `JobHandler`, `DeliveryChannel`, `PasswordEncoder` |
| [State](#state) | Behavioural | Legal visit transitions with role and time guards | `VisitState`, `VisitTransitionService` |
| [Observer / domain events](#observer--domain-events) | Behavioural | A cancellation starts recovery; a fill closes the vacancy | `VisitCancelled`, `VisitBooked`, `VisitMoved`, `ReservationClosed`, `SlotsBlocked`, `CapacityAdded`; `RecoveryListeners`, `CaseService` |
| [Command + idempotency](#command-and-idempotency) | Behavioural | Retried writes give the stored answer, never a second booking | `IdempotencyGuard`, `request_result` |
| [Sealed result types](#sealed-result-types) | Functional | The engine's decisions are values the compiler checks exhaustively | `Deadline`, `NextStep`, `JobHandler.Outcome` |
| [State, one class per answer](#state) | Behavioural | What may happen next to a clinic's request | `RequestState` |
| [Decorator](#decorator) | Structural | Every connection knows which clinic it works for | `TenantDataSource` |
| [Circuit breaker](#circuit-breaker) | Resilience | A failing WhatsApp does not tie up the workers | `CloudApiGateway` (Resilience4j) |
| [Idempotent consumer](#idempotent-consumer) | Integration | A reply delivered twice accepts once | `InboundProcessor`, `whatsapp_inbound` |
| [Value object](#value-object) | Domain | A phone number is valid or does not exist | `PhoneNumber` |
| [Token bucket](#token-bucket) | Resilience | Public search and forms cannot be flooded | `TokenBucket`, `PublicRateLimitFilter` |
| [Ledger](#ledger) | Domain | What a patient paid never drifts from its payments | `BillService`, `bill_payment` |
| [Repository](#repository) | Architectural | Collection-like access to simple aggregates | Spring Data repositories in `directory` |
| [Transactional outbox](#transactional-outbox) | Integration | Never lose a notification or a recovery step | `OutboxWriter`, `OutboxDispatcher` |
| [Observer over the wire](#server-sent-events-as-hints) | Integration | Screens refresh when something changes | `LiveHub`, `useLiveUpdates` |

## Facade
`SignInService` hides four collaborators (password check, session store, refresh tokens, access-token issuer) behind three methods: `signIn`, `refresh`, `signOut`. The controller never sees the moving parts.

## Adapter
`ActorJwtConverter` adapts Spring's `Jwt` to our `ActorAuthentication`. In delivery, `InboxChannel` (a row in `inbox_item`) and `SandboxEmailChannel` (SMTP to `.test` addresses only) adapt two very different mechanisms to one `DeliveryChannel` interface, so `NotificationHandler` just loops over the enabled channels.

## Ports and adapters (hexagonal)
A port is an interface owned by the inner module; an adapter implements it in an outer one. `common.security` owns `SessionRevocationCheck`; `identity` implements it. `booking` owns `DisruptionCaseGuard` ("is this visit's case still open?"); `disruption` implements it. Without the port, booking would have to import disruption while disruption already calls booking: a cycle that `ModularityTest` would reject.

## Builder
`JwtClaimsSet.builder()` in `AccessTokenIssuer` adds optional claims (`patient_id` only for patients, `doctor_id` only for doctors) without a constructor with ten nullable arguments. `ResponseCookie.from(...)` builds the refresh cookie.

## Proxy
Spring wraps beans in proxies to add behaviour around a method call. `@Cacheable` on `AuthSessions.isActive` returns a cached answer; `@Transactional` opens and commits a transaction; `@PreAuthorize` checks the role first. Two traps we hit and documented: a call from inside the same class bypasses the proxy, and a `RuntimeException` that crosses a `@Transactional` proxy marks the whole transaction rollback-only even if the caller catches it. That second trap is why `ProposalService.send` runs each proposal in its own `REQUIRES_NEW` transaction instead of catching errors inside one.

## Template Method
`BookingCommand<T, R>.run()` is `final` and fixes the order every booking write must follow (spec 14.3):

1. `discover()` reads ids without locks,
2. `lock()` takes row locks in the global order doctor, patient, slots, reservations, visits,
3. the clock is read again **after** the locks (a hold that expired while we waited must fail),
4. `guard()` checks the business rules on the locked rows,
5. `apply()` writes.

Each operation (`hold`, `consume`, `cancel`, `applyAbsence` ...) is an anonymous subclass that fills in the steps. Forgetting to re-read the clock, or locking in the wrong order, is impossible by construction.

## Chain of Responsibility
Spring Security is a chain of filters. The recovery engine uses the same idea for its 11 eligibility checks (spec 8.3): `EligibilityRule.CHAIN` is an ordered list of small rules (`ENTRY_INACTIVE`, `OPTED_OUT`, `DOCTOR_MISMATCH`, ... `DAILY_LIMIT`). Each returns an exclusion reason or passes; the first reason is recorded in `offer_skip`. Adding a rule is adding a line, the engine does not change (open/closed principle).

## Strategy
`RecoveryPolicy` is the set of tunable numbers (offer window, cutoff, minimum reply time, daily limit, shared or split queue). The live system builds it from configuration; the policy simulator builds variants (`withOfferWindow(5 min)`, `15 min`) and replays the same days through the same `RecoveryEngine`. `JobHandler` implementations are strategies picked by event type in `OutboxDispatcher`. Feature flags (`carerelay.features.*`) switch P1 behaviour on and off.

## State
`VisitState` is an enum whose constants know their legal next states; the manual transitions also carry the role allowed to make them and a time guard ("check-in opens 30 minutes before the start", "a no-show only after the scheduled end"). `VisitTransitionService` asks `VisitState.find(from, to, role)` and answers 409 `INVALID_TRANSITION` or 403. The database repeats the rule with `CHECK` constraints and partial unique indexes.

`RequestState` (clinic onboarding) uses the other form of the pattern: every constant overrides only the moves it allows (`approve`, `ask`, `reject`, `resubmit`), and the default refuses. There is no table and no `if`, and a new state is safe until someone allows a move.

## Decorator
`TenantDataSource` wraps the connection pool and adds one thing to `getConnection()`: it tells PostgreSQL which clinic the request belongs to. No query and no service changed. See [ADR 0010](adr/0010-tenant-row-security.md).

## Circuit breaker
After half of the last calls fail, `CloudApiGateway` stops calling WhatsApp for 30 seconds and fails at once, instead of letting each worker wait for a timeout. The outbox retries later. A refusal such as "not on WhatsApp" is an answer, not an outage, and never opens the circuit.

## Idempotent consumer
Meta may deliver one webhook several times. `InboundProcessor` first inserts the provider's message id into `whatsapp_inbound`, where it is the primary key; if the row exists, nothing else happens.

## Value object
`PhoneNumber` can only be made from a valid number and always holds the international form, so `98765 43210` and `+91 98765-43210` are the same patient. No other code cleans or checks numbers.

## Token bucket
Each address has a bucket that refills steadily. A short burst is fine, a flood gets 429 with `Retry-After`. The buckets live in memory, which fits one instance; several would need a shared store.

## Ledger
`bill_payment` rows are only added; a trigger refuses changing or deleting them, and refuses a payment above what is due ([ADR 0017](adr/0017-rules-kept-by-the-database.md)). Paid, part paid and due are always computed from them, so there is no stored balance that could be wrong. Money is `numeric` and `BigDecimal`, never a float.

## Observer / domain events
Booking publishes records such as `VisitCancelled`, `VisitBooked`, `VisitMoved`, `ReservationClosed`. Recovery (`RecoveryListeners`) and disruption (`CaseService`) listen with plain `@EventListener`, which runs **synchronously inside the publisher's transaction**: the vacancy row and the outbox job commit together with the cancellation, or not at all. Booking never imports waitlist or disruption. Slow or failure-prone work (sending messages, choosing the next candidate) is not done in the listener; the listener only writes an outbox job. See [ADR 0008](adr/0008-synchronous-domain-events-plus-outbox.md).

## Command and idempotency
Every booking-type write carries an `Idempotency-Key` header. `IdempotencyGuard.execute(actor, command, key, target, body, work)` opens the transaction, inserts a `request_result` row (unique on actor + command + key), runs the work and stores the response in the same transaction. A retry with the same key and body gets the stored response with `Idempotent-Replay: true`; the same key with a different body gets 409 `KEY_REUSED`. See [ADR 0007](adr/0007-idempotency-keys.md).

## Sealed result types
Java 21 sealed interfaces make the engine's answers explicit: `Deadline` is `OfferUntil | Skip | CutoffPassed`; `NextStep` is `MakeOffer | ReleaseToPublic | AwaitStartThenUnfilled | CloseUnfilled`. `RecoveryCoordinator` switches over them with record patterns, and the compiler fails the build if a case is missing.

## Repository
Spring Data repositories (`DoctorRepository`, `SpecialtyRepository`, `LocationRepository`) give collection-like access for simple CRUD. Locking and range queries use `JdbcClient` with explicit SQL, because the locks and their order must be visible.

## Transactional outbox
Writing "send this message" or "run the next recovery step" as a row in the same transaction as the business change guarantees both happen or neither does. `OutboxDispatcher` claims due rows with `FOR UPDATE SKIP LOCKED` and a 30-second lease, runs the handler in a new transaction, and retries after 15 s and 60 s before marking the job FAILED and alerting staff. Handlers re-check relevance (an offer that already expired is SKIPPED, never delivered), and unique `dedupe_key` / `(recipient, event_key)` make a retry harmless.

## Server-Sent Events as hints
`LiveHub` keeps one `SseEmitter` per open screen and, **after commit**, sends a tiny hint ("APPOINTMENT changed"). The browser never trusts the hint's data: `useLiveUpdates` invalidates the matching TanStack Query caches and re-reads the authoritative API. After a disconnect it refreshes everything, so a missed hint costs one refetch, never a wrong screen. See [ADR 0009](adr/0009-sse-hints-not-state.md).

## Strategy enum
`CancelReason` keeps what follows from each reason (final state, offer the time again or not, tell the patient or not) beside the reason itself. `VisitTransitionService` has no `if` per reason; a new one is one more constant. `FileKind` does the same for report files: first bytes, content type and extension.

## Reuse by narrow seam
`StaffRefillService` and the automatic engine share everything except who chooses. `RecoveryCoordinator.offer` is the one place that reserves a time and writes the question, so a person's choice cannot skip a rule the engine obeys.
