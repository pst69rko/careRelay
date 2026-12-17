# Design patterns

Each pattern below is used because a CareRelay feature needs it, not for its own sake. "Built" means it is in the code today.

| Pattern | Kind | Feature that needs it | Class(es) | Status |
|---|---|---|---|---|
| [Facade](#facade) | Structural | One call for the whole sign-in flow | `SignInService` | Built |
| [Adapter](#adapter) | Structural | Turn a verified JWT into our `Actor`; plug storage into a security port | `ActorJwtConverter`, `AuthSessions` | Built |
| [Ports and adapters](#ports-and-adapters-hexagonal) | Architectural | Keep `common` free of business modules | `SessionRevocationCheck` | Built |
| [Builder](#builder) | Creational | Assemble JWT claims and slots step by step | `JwtClaimsSet.builder()`, `ResponseCookie.from()` | Built |
| [Proxy](#proxy) | Structural | Caching and transactions without touching business code | Spring AOP proxies for `@Cacheable`, `@Transactional`, `@PreAuthorize` | Built |
| [Chain of Responsibility](#chain-of-responsibility) | Behavioural | Security filters; the 11 waitlist eligibility checks | `SecurityFilterChain`; `EligibilityRule` chain | Built / Week 3 |
| [Strategy](#strategy) | Behavioural | Swap waitlist ranking and offer-deadline rules; policy simulation | `RankingStrategy`, `DeadlineStrategy`, `PasswordEncoder` | Week 3 (Built for passwords) |
| [State](#state) | Behavioural | Legal transitions for slot, visit, offer, vacancy | `VisitState.canMoveTo`, `OfferState` | Week 2-3 |
| [Observer / domain events](#observer--domain-events) | Behavioural | A cancellation starts recovery; an offer triggers a message | `ApplicationEventPublisher`, `@TransactionalEventListener` | Week 2-3 |
| [Command](#command) | Behavioural | Staff and patient actions with idempotency and audit | `BookingCommand` sealed records | Week 2 |
| [Template Method](#template-method) | Behavioural | Every background job: claim, recheck, handle, retry | `AbstractJob` | Week 2 |
| [Factory](#factory) | Creational | Create the right offer and delivery for a channel | `OfferFactory`, `DeliveryChannelFactory` | Week 3 |
| [Specification](#specification) | Behavioural | Composable slot and admin search filters | `SlotSpecifications` (JPA `Specification`) | Week 2 |
| [Repository](#repository) | Architectural | Collection-like access to aggregates | Spring Data repositories in `directory` | Built |
| [Transactional outbox](#transactional-outbox) | Integration | Never lose a notification or a recovery step | `OutboxWriter`, `OutboxDispatcher` | Week 2 |

## Facade
`SignInService` hides four collaborators (password check, session store, refresh tokens, access-token issuer) behind three methods: `signIn`, `refresh`, `signOut`. The controller never sees the moving parts.

## Adapter
`ActorJwtConverter` adapts Spring's `Jwt` to our `ActorAuthentication`, so the rest of the code keeps using `CurrentActor.require()` exactly as before the move to JWT. `AuthSessions` adapts a JDBC table to the `SessionRevocationCheck` interface. Later, `InboxChannel`, `CallTaskChannel` and `EmailChannel` adapt three very different delivery mechanisms to one `DeliveryChannel` interface.

## Ports and adapters (hexagonal)
A port is an interface owned by the core; an adapter implements it at the edge. `common.security` owns `SessionRevocationCheck`; `identity` implements it. The recovery engine (Week 3) will take plain records in and return a `NextStep` out, with no Spring or SQL inside, which is why it can be unit tested exhaustively and replayed by the policy simulator.

## Builder
`JwtClaimsSet.builder()` in `AccessTokenIssuer` adds optional claims (`patient_id` only for patients, `doctor_id` only for doctors) without a constructor with ten nullable arguments. `ResponseCookie.from(...)` builds the refresh cookie.

## Proxy
Spring wraps beans in proxies to add behaviour around a method call. `@Cacheable` on `AuthSessions.isActive` returns a cached answer without running the method; `@Transactional` opens and commits a transaction; `@PreAuthorize` checks the role first. A known trap: calling such a method from inside the same class bypasses the proxy, which is why caching lives on `AuthSessions` and not inside `SignInService`.

## Chain of Responsibility
Spring Security itself is a chain: each filter handles its concern (trace id, CSRF, bearer token, authorisation) and passes the request on. The recovery engine (Week 3) uses the same idea for its 11 eligibility checks: each `EligibilityRule` either returns an exclusion reason or passes the entry to the next rule, and the first reason found is logged.

## Strategy
`PasswordEncoder` is a strategy already (`DelegatingPasswordEncoder` picks BCrypt or Argon2 by the hash prefix). In Week 3, `RankingStrategy` (FIFO by join time today) and `DeadlineStrategy` (min(now + 10 min, start - max(20 min, notice))) are interfaces, so the policy simulator can replay a day with "most urgent first" and compare fill rates.

## State
Each lifecycle enum knows its legal next states (`canMoveTo`). Services call `transition(target)`, which throws `INVALID_TRANSITION` (409) otherwise. The database repeats the rule with `CHECK` constraints and partial unique indexes.

## Observer / domain events
Booking publishes `VisitCancelled`; recovery listens with `@TransactionalEventListener(phase = AFTER_COMMIT)`, so recovery only starts if the cancellation really committed. Booking does not import recovery, which keeps the module graph acyclic. For durability the listener writes an outbox job rather than doing the work in memory.

## Command
Each write is a record (`HoldCommand`, `ConfirmCommand`, ...) carrying the actor, the idempotency key and the inputs. Commands can be hashed for idempotency, logged for audit, and replayed in tests.

## Template Method
`AbstractJob.run(job)` is `final` and fixes the order: claim with a lease, `isStillRelevant`, `handle`, mark DONE, or retry with backoff and finally FAILED. Subclasses (`OfferNotificationJob`, `ReminderJob`, `RecoveryNextJob`) only implement the two abstract steps.

## Factory
`OfferFactory` builds a PENDING offer plus its exclusive reservation and deadline in one place, so every offer is created consistently. `DeliveryChannelFactory` picks inbox or call task from the patient's preference.

## Specification
Search filters (doctor, specialty, date range, location) are small `Specification<Slot>` objects combined with `and()`, instead of one query string built with many `if`s.

## Repository
Spring Data repositories (`DoctorRepository`, `SpecialtyRepository`, `LocationRepository`) give collection-like access for simple CRUD. Locking and range queries use `JdbcClient` directly, because explicit SQL is clearer there.

## Transactional outbox
Writing "send this message" as a row in the same transaction as the business change guarantees both happen or neither does. A worker then delivers it at least once; handlers are idempotent (unique `dedupe_key`) so a retry never sends twice.
