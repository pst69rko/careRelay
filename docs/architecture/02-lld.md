# Low-level design (LLD)

This document goes one level below the [HLD](01-hld.md): the classes inside each module, how they collaborate in the main flows, and the state machines they enforce. All modules are built. Each module section opens with an **As built** paragraph naming the real classes; the diagrams were drawn before the code, so where a name differs, the paragraph wins.

## 1. Design principles applied

| Principle | How it shows up |
|---|---|
| **Single responsibility** | `AccessTokenIssuer` only mints tokens; `RefreshTokens` only stores and rotates refresh tokens; `SignInService` only orchestrates them |
| **Open/closed** | New waitlist eligibility rules are new `EligibilityRule` classes added to the chain; the engine does not change |
| **Liskov substitution** | Any `DeliveryChannel` (inbox, call task, email) can stand in for another; the dispatcher never checks the concrete type |
| **Interface segregation** | `SessionRevocationCheck` exposes one method, the only one the security layer needs |
| **Dependency inversion** | `common.security` depends on the `SessionRevocationCheck` port; `identity` supplies the adapter. High-level policy never imports low-level storage |
| **Hexagonal architecture** | Core rules (slot generator, recovery engine) are pure Java with no Spring or SQL; controllers and jobs are inbound adapters; JDBC/JPA and delivery channels are outbound adapters |
| **DTOs apart from entities** | Request and response records (`LoginRequest`, `TokenResponse`, `ScheduleDtos`) never expose JPA entities |
| **Fail fast at the edge** | Bean Validation on every request record; the database constraints are the last line of defence |

## 2. Identity and security (built)

```mermaid
classDiagram
    direction LR
    class SecurityConfig {
        +filterChain(HttpSecurity) SecurityFilterChain
        +passwordEncoder() PasswordEncoder
    }
    class JwtKeyConfig {
        +signingKey(SecurityProperties) RSAKey
        +jwtEncoder(JWKSource) JwtEncoder
        +jwtDecoder(RSAKey, Clock, SessionRevocationCheck) JwtDecoder
    }
    class ActorJwtConverter {
        +convert(Jwt) ActorAuthentication
    }
    class ActorAuthentication {
        -Actor actor
        -Jwt token
        -UUID sessionId
    }
    class Actor {
        <<record>>
        UUID userId
        UUID clinicId
        Role role
        UUID patientId
        UUID doctorId
    }
    class SessionRevocationCheck {
        <<interface>>
        +isActive(UUID sessionId) boolean
    }
    class SessionController {
        +login(LoginRequest) TokenResponse
        +refresh(cookie) TokenResponse
        +logout(Authentication)
        +me() MeResponse
    }
    class SignInService {
        +signIn(clinicId, login, password) TokenPair
        +refresh(String refreshToken) TokenPair
        +signOut(UUID sessionId)
    }
    class AccountService {
        +registerPatient(...) Registered
        +authenticate(clinicId, login, password) Actor
        +loadActor(UUID userId) Optional~Actor~
    }
    class AuthSessions {
        +open(clinicId, userId) UUID
        +isActive(UUID) boolean  «@Cacheable»
        +revoke(UUID, reason)  «@CacheEvict»
    }
    class RefreshTokens {
        +issue(sessionId) Issued
        +findForUpdate(String) Optional~Stored~
        +markUsed(UUID)
    }
    class AccessTokenIssuer {
        +issue(Actor, sessionId) AccessToken
    }

    SecurityConfig ..> ActorJwtConverter
    JwtKeyConfig ..> SessionRevocationCheck : validator uses
    ActorJwtConverter ..> ActorAuthentication : creates
    ActorAuthentication o-- Actor
    SessionController --> SignInService
    SignInService --> AccountService
    SignInService --> AuthSessions
    SignInService --> RefreshTokens
    SignInService --> AccessTokenIssuer
    AuthSessions ..|> SessionRevocationCheck
```

`common.security` (top half) knows nothing about how sessions are stored; `identity` (bottom half) plugs in through `SessionRevocationCheck`. That is dependency inversion, and it is what keeps the Spring Modulith check green.

## 3. Availability (built)

```mermaid
classDiagram
    direction LR
    class ScheduleController
    class ScheduleService {
        +preview(doctorId, rules) Preview
        +publish(doctorId, version, rules) Result
    }
    class SlotGenerator {
        <<pure>>
        +generate(rules, exceptions, window) List~SlotSpec~
    }
    class SlotGenerationJob {
        +runAll()  «@Scheduled 00:15 IST»
    }
    class SlotSearchService {
        +search(criteria, actor) Page
    }
    class SlotController
    ScheduleController --> ScheduleService
    ScheduleService --> SlotGenerator
    SlotGenerationJob --> SlotGenerator
    SlotController --> SlotSearchService
```

`SlotGenerator` is a pure function of (rules, exceptions, date window), which is why it has thirteen plain unit tests with no Spring context. Publishing compares the generated set with stored slots and only inserts or retires the difference, so running it twice changes nothing (idempotent).

## 4. Booking (built)

**As built.** `BookingController` → `IdempotencyGuard` (owns the transaction) → `BookingService` (`Propagation.MANDATORY`). Each write is a `BookingCommand` (Template Method: discover, lock, re-read clock, guard, apply). `BookingStore` holds every locking query (`lockDoctor`, `lockPatient`, `lockSlot`, `lockReservation`, `lockVisit`, `NOWAIT` peeks). One method, `consume(reservation)`, turns any HOLD, OFFER or PROPOSAL reservation into a visit, so self-service booking, staff booking, offer acceptance, proposal acceptance and walk-in assignment all share the same checks. A move is a hold with `priorVisitId`; confirm marks the old visit MOVED and creates the successor with `prior_id` in one transaction. Patient cancellation more than 20 minutes ahead puts the slot in RECOVERY; later than that it goes straight back to AVAILABLE and staff get a late-cancel alert. `VisitState` + `VisitTransitionService` handle check-in, start, complete, no-show and left-unseen. `ReservationExpirer` closes expired holds and offers every 5 s. Events published: `VisitBooked`, `VisitMoved`, `VisitCancelled`, `ReservationClosed`, `SlotsBlocked`.

The diagram below is the original design; names differ slightly from the code (for example there is no separate `move()` method).


```mermaid
classDiagram
    direction LR
    class BookingController
    class BookingService {
        +hold(cmd) Reservation
        +confirm(cmd) Appointment
        +move(cmd) Appointment
        +cancel(cmd) Appointment
        +confirmFromOffer(cmd) Appointment
    }
    class BookingCommand {
        <<sealed interface>>
        idempotencyKey
        actor
    }
    class HoldCommand
    class ConfirmCommand
    class MoveCommand
    class CancelCommand
    class IdempotencyGuard {
        +execute(key, hash, Supplier) Result
    }
    class LockOrder {
        +lock(doctorIds, patientIds, slotIds, ...)
    }
    class VisitState {
        <<enum>>
        BOOKED
        CHECKED_IN
        IN_PROGRESS
        COMPLETED
        CANCELLED_PATIENT
        MOVED
        +canMoveTo(VisitState) boolean
    }
    class VisitTransitionService {
        +transition(visitId, target, actor)
    }
    class DomainEvents {
        VisitCancelled
        VisitMoved
        VisitBooked
    }
    BookingController --> BookingService
    BookingService ..> BookingCommand
    HoldCommand ..|> BookingCommand
    ConfirmCommand ..|> BookingCommand
    MoveCommand ..|> BookingCommand
    CancelCommand ..|> BookingCommand
    BookingService --> IdempotencyGuard
    BookingService --> LockOrder
    VisitTransitionService --> VisitState
    BookingService ..> DomainEvents : publishes
```

Every write follows the same template: authorise, claim the idempotency key, discover ids, lock in the fixed order, re-read the clock, check guards, write business rows plus audit plus outbox, commit. A Template Method base (`AbstractBookingCommandHandler`) holds that skeleton so each command only fills in its own guard and writes.

## 5. Waitlist and recovery (built)

**As built.** Pure engine in `waitlist.engine` (`RecoveryEngine`, `EligibilityRule.CHAIN`, `RecoveryPolicy`, sealed `Deadline` and `NextStep`), exposed to the simulation module as the Modulith named interface `engine`. `RecoveryListeners` reacts to booking events (open a RECOVERY vacancy and enqueue `RECOVERY_NEXT`; mark FILLED with its channel; open a REVIEW vacancy for a slot freed by a move, linked through `source_vacancy_id`). `RecoveryCoordinator.runNext` locks the vacancy, reads live patient state, asks the engine and applies the answer: create the exclusive OFFER reservation and offer, write `offer_skip` rows, release to public, or wait and close UNFILLED at start. `OfferService.reply` accepts through `BookingService.consume` and declines through `BookingService.close`. `CallTaskService` covers phone offers; `VacancyService` covers the REVIEW queue (A-01: 30-minute deadline, then automatic public release and an overdue task).


```mermaid
classDiagram
    direction TB
    class RecoveryEngine {
        <<pure>>
        +offerDeadline(now, slotStart, notice) Instant
        +exclusionFor(entry, vacancy, ctx) Optional~Reason~
        +rankEligible(entries, vacancy, ctx) List
        +nextStep(now, vacancy, ranked) NextStep
    }
    class NextStep {
        <<sealed interface>>
    }
    class MakeOffer
    class ReleaseToPublic
    class AwaitStartThenUnfilled
    class CloseUnfilled
    class EligibilityRule {
        <<interface>>
        +check(entry, vacancy, ctx) Optional~Reason~
    }
    class SameDoctorRule
    class DateRangeRule
    class DailyOfferLimitRule
    class NoticeWindowRule
    class RankingStrategy {
        <<interface>>
        +rank(List) List
    }
    class FifoByJoinTime
    class DeadlineStrategy {
        <<interface>>
        +deadline(now, start, notice) Instant
    }
    class RecoveryCoordinator {
        +onVisitCancelled(VisitCancelled)  «@TransactionalEventListener»
        +runNext(vacancyId)
    }
    class OfferReplyService {
        +accept(offerId, key)
        +decline(offerId)
    }
    class OfferState {
        <<enum>>
        PENDING
        ACCEPTED
        DECLINED
        EXPIRED
        REVOKED
        DELIVERY_FAILED
    }

    MakeOffer ..|> NextStep
    ReleaseToPublic ..|> NextStep
    AwaitStartThenUnfilled ..|> NextStep
    CloseUnfilled ..|> NextStep
    RecoveryEngine --> EligibilityRule : chain of 11
    SameDoctorRule ..|> EligibilityRule
    DateRangeRule ..|> EligibilityRule
    DailyOfferLimitRule ..|> EligibilityRule
    NoticeWindowRule ..|> EligibilityRule
    RecoveryEngine --> RankingStrategy
    RecoveryEngine --> DeadlineStrategy
    FifoByJoinTime ..|> RankingStrategy
    RecoveryCoordinator --> RecoveryEngine
    RecoveryCoordinator --> OfferState
    OfferReplyService ..> BookingService : confirmFromOffer
```

- `RecoveryEngine` is pure: given snapshots (Java records) it returns a decision as a **sealed interface**, so a `switch` over `NextStep` is checked for completeness by the compiler.
- `RecoveryCoordinator` performs the side effects of that decision (lock, write offer, enqueue outbox) inside one transaction.
- The policy simulator (P1) replays history with a different `RankingStrategy` or `DeadlineStrategy` and compares fill rates.

## 6. Disruption and delivery (built)

**As built.** `AbsenceService.preview/create/lift` (create is idempotent for the same doctor and interval and refuses while a visit is checked in; lift refuses while cases are open). `BookingService.applyAbsence` blocks the slots, revokes holds and offers and marks visits DISRUPTED; `CaseService` opens one case per visit, implements the `DisruptionCaseGuard` port, and resolves a case when its visit is moved or cancelled with a follow-up. `ProposalService` (P1) suggests the nearest free time with the same doctor and sends proposals in bulk, each in its own transaction. Delivery: `OutboxDispatcher` (claim with lease, handler, retries, FAILED + staff alert, pause for drills), `NotificationHandler` over `DeliveryChannel` adapters (`InboxChannel`, `SandboxEmailChannel`), `InboxController`, `OpsController`, `Housekeeping`.


```mermaid
classDiagram
    direction LR
    class AbsenceService {
        +preview(doctorId, interval) Impact
        +confirm(cmd) Absence
        +lift(absenceId)
    }
    class CaseService {
        +recordContact(caseId, status)
        +resolveByMove(caseId, slotId)
        +resolveByCancel(caseId, outcome)
    }
    class OutboxWriter {
        +enqueue(kind, payload, dueAt)
    }
    class OutboxDispatcher {
        +tick()  «@Scheduled 5 s»
    }
    class AbstractJob {
        <<abstract>>
        +run(job) final
        #handle(job)*
        #isStillRelevant(job)*
    }
    class DeliveryChannel {
        <<interface>>
        +deliver(Message) DeliveryResult
    }
    class InboxChannel
    class CallTaskChannel
    class EmailChannel
    AbsenceService --> CaseService
    AbsenceService --> OutboxWriter
    OutboxDispatcher --> AbstractJob
    AbstractJob <|-- OfferNotificationJob
    AbstractJob <|-- ReminderJob
    AbstractJob <|-- RecoveryNextJob
    OfferNotificationJob --> DeliveryChannel
    InboxChannel ..|> DeliveryChannel
    CallTaskChannel ..|> DeliveryChannel
    EmailChannel ..|> DeliveryChannel
```

`AbstractJob.run` is the Template Method: claim with a lease, check `isStillRelevant` (a cancelled visit needs no reminder), call `handle`, mark DONE or schedule a retry at +15 s then +60 s, and mark FAILED with a staff alert when retries run out.

## 6a. Clinic-first modules (built)

**As built.** `PatientController.book` runs hold and confirm under one `IdempotencyGuard`, so a booking for a patient is one commit through the same `BookingService` as every other booking; a time that was just taken answers 409. `PatientService` reuses a patient with the same name and number, and takes a PostgreSQL advisory lock on that pair so two clicks cannot create two records. `BillService` locks the clinic row to give bill numbers without gaps, keeps payments as rows that are only ever added, and works out paid, part paid and due from them. `SearchService` matches with `pg_trgm` similarity and a shared specialty list with synonyms ("bone doctor" finds Orthopedics). `PublicRateLimitFilter` keeps one `TokenBucket` per address in Caffeine.

### Cancellation and the waiting list when the patient only has WhatsApp

```mermaid
sequenceDiagram
    autonumber
    participant H as Hospital administrator
    participant CR as CareRelay
    participant O as Outbox worker
    participant W as WhatsApp
    participant P as Next waiting patient
    H->>CR: cancel Maya's 11:00 visit
    CR->>CR: visit cancelled, time kept for the waiting list, jobs written, COMMIT
    O->>W: "Your visit is cancelled" to Maya
    O->>CR: choose the next patient, hold the time for 15 minutes
    O->>W: "A time is free" with Accept and No thanks
    W->>P: message
    alt Accept in time
        P->>W: tap Accept
        W->>CR: webhook (signature checked, message id stored once)
        CR->>CR: OfferService.reply: visit booked
        O->>W: "Your visit is booked"
    else No thanks, or 15 minutes pass
        CR->>CR: time goes to the next patient, then to search
    else Not on WhatsApp, or no consent
        O->>CR: call task for the clinic, with the text to read out
    end
```

### Clinic request

```mermaid
stateDiagram-v2
    [*] --> PENDING: form sent
    PENDING --> NEEDS_INFO: platform admin asks
    NEEDS_INFO --> PENDING: applicant answers
    PENDING --> APPROVED
    NEEDS_INFO --> APPROVED
    PENDING --> REJECTED
    NEEDS_INFO --> REJECTED
    APPROVED --> [*]: clinic and administrator created
    REJECTED --> [*]
```

## 7. Sequence diagrams

### 7.1 Sign-in, API call, refresh and sign-out (built)

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser (SPA)
    participant F as Security filter chain
    participant C as SessionController
    participant S as SignInService
    participant D as PostgreSQL
    B->>C: POST /api/v1/session {login, password} + X-XSRF-TOKEN
    C->>S: signIn(clinic, login, password)
    S->>D: user_account FOR UPDATE, check BCrypt hash, reset failure count
    S->>D: INSERT auth_session, INSERT refresh_token (SHA-256 hash)
    S-->>C: access JWT (RS256, 15 min) + refresh token
    C-->>B: 200 {accessToken, expiresIn: 900, me} + Set-Cookie CR_REFRESH (HttpOnly, SameSite=Strict)
    B->>F: GET /api/v1/appointments, Authorization: Bearer JWT
    F->>F: verify signature, exp, iss, aud
    F->>D: session active? (cached 30 s)
    F->>C: SecurityContext = ActorAuthentication(Actor from claims)
    Note over B: 15 minutes later the API answers 401
    B->>C: POST /api/v1/session/refresh (cookie) + X-XSRF-TOKEN
    C->>S: refresh(token)
    S->>D: refresh_token + auth_session FOR UPDATE
    alt token unused and session active
        S->>D: mark used, INSERT successor
        C-->>B: 200 new access JWT + new cookie
    else token already used (stolen copy)
        S->>D: revoke auth_session, audit REFRESH_TOKEN_REUSED
        C-->>B: 401 + clear cookie
    end
    B->>C: DELETE /api/v1/session (Bearer)
    C->>S: signOut(sid)
    S->>D: auth_session.revoked_at = now, evict cache
```

### 7.2 Confirm a booking (built)

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant BS as BookingService
    participant D as PostgreSQL
    participant W as OutboxDispatcher
    B->>BS: POST /holds/{id}/confirm, Idempotency-Key
    BS->>D: INSERT request_result (claim key) or return stored result
    BS->>D: lock doctor, patient, slot, reservation FOR UPDATE (fixed order)
    Note over BS: re-read clock: hold not expired, owner, cutoff, no overlap, version
    BS->>D: INSERT appointment, reservation CONSUMED, slot BOOKED, decision_event, outbox_job, COMMIT
    BS-->>B: 201 {appointmentId, reference}
    W->>D: claim due jobs FOR UPDATE SKIP LOCKED (lease 30 s)
    W->>D: INSERT inbox_item "Visit confirmed", job DONE
```

### 7.3 Cancellation recovery (built, replayed by T06)

```mermaid
sequenceDiagram
    autonumber
    participant P as Patient A
    participant BS as BookingService
    participant RC as RecoveryCoordinator
    participant E as RecoveryEngine (pure)
    participant D as PostgreSQL
    participant Q as Patient B (waitlist)
    P->>BS: POST /appointments/{id}/cancel
    BS->>D: visit CANCELLED_PATIENT, vacancy RECOVERY, slot RECOVERY, COMMIT
    BS-)RC: VisitCancelled (after commit)
    RC->>D: lock vacancy, load entries and offer history
    RC->>E: nextStep(now, vacancy, rankEligible(entries))
    E-->>RC: MakeOffer(entry B, expiresAt = min(now+10m, start - max(20m, notice)))
    RC->>D: offer PENDING, OFFER reservation, slot OFFERED, outbox OFFER_CREATED, COMMIT
    D--)Q: inbox item / staff call task (outbox)
    alt B accepts before expiry
        Q->>BS: confirmFromOffer (same booking transaction as 7.2)
        BS->>D: visit BOOKED for B, offer ACCEPTED, vacancy FILLED (WAITLIST)
    else B declines or the offer expires
        RC->>D: offer EXPIRED, slot RECOVERY, job RECOVERY_NEXT
        RC->>E: nextStep again: next candidate, or ReleaseToPublic
    end
```

### 7.4 Doctor absence (built, tested by T07)

```mermaid
sequenceDiagram
    autonumber
    participant A as Admin
    participant AS as AbsenceService
    participant D as PostgreSQL
    participant CS as CaseService
    A->>AS: POST /absences/preview {doctor, interval}
    AS->>D: affected slots, holds, offers, visits
    AS-->>A: impact list (409 ACTIVE_SESSION if a visit is CHECKED_IN)
    A->>AS: POST /absences {scheduleVersion}, Idempotency-Key
    AS->>D: lock doctor, then slots, reservations, visits, offers
    AS->>D: free slots BLOCKED, holds and offers REVOKED, visits DISRUPTED
    AS->>D: one OPEN disruption_case per visit (unique), outbox notifications, COMMIT
    A->>CS: record contact, then resolve by move (same doctor) or cancel
    CS->>D: case RESOLVED, visit MOVED or CANCELLED_PROVIDER
```

## 8. State machines

These come from the build spec section 7 and are enforced in code by enums whose `canMoveTo` method lists the legal targets (State pattern), backed by `CHECK` constraints in the database.

### 8.1 Slot

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE: generated
    AVAILABLE --> HELD: hold created
    HELD --> AVAILABLE: released / expired
    HELD --> BOOKED: confirmed
    BOOKED --> RECOVERY: patient cancel, more than 20 min left
    BOOKED --> REVIEW: patient moved away
    RECOVERY --> OFFERED: offer created
    OFFERED --> RECOVERY: declined / expired / revoked
    OFFERED --> BOOKED: offer accepted
    RECOVERY --> AVAILABLE: no candidate, released to public
    REVIEW --> RECOVERY: staff release to waitlist
    REVIEW --> AVAILABLE: publish now / review overdue
    AVAILABLE --> RETIRED: schedule change
    AVAILABLE --> BLOCKED: absence
    BOOKED --> BLOCKED: absence (visit DISRUPTED)
    BLOCKED --> RETIRED: absence lifted
```

### 8.2 Visit (appointment)

```mermaid
stateDiagram-v2
    [*] --> BOOKED: confirm / offer accept / move successor
    BOOKED --> CHECKED_IN: staff
    CHECKED_IN --> BOOKED: staff undo, before end
    CHECKED_IN --> IN_PROGRESS: assigned doctor
    IN_PROGRESS --> COMPLETED: assigned doctor
    CHECKED_IN --> LEFT_UNSEEN: staff
    CHECKED_IN --> CANCELLED_PROVIDER: staff
    BOOKED --> CANCELLED_PATIENT: patient or staff, before start
    BOOKED --> MOVED: booking service
    BOOKED --> NO_SHOW: staff, after end
    BOOKED --> DISRUPTED: absence
    DISRUPTED --> MOVED: case resolved by move
    DISRUPTED --> CANCELLED_PROVIDER: case resolved by cancel
    COMPLETED --> [*]
    CANCELLED_PATIENT --> [*]
    CANCELLED_PROVIDER --> [*]
    MOVED --> [*]
    NO_SHOW --> [*]
    LEFT_UNSEEN --> [*]
```

### 8.3 Offer

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING: created with exclusive reservation
    PENDING --> ACCEPTED: valid reply before expiry
    PENDING --> DECLINED: patient or staff-recorded decline
    PENDING --> EXPIRED: now reaches expires_at
    PENDING --> REVOKED: absence, entry withdrawn, visit moved
    PENDING --> DELIVERY_FAILED: inbox or call task not created
    ACCEPTED --> [*]
    DECLINED --> [*]
    EXPIRED --> [*]
    REVOKED --> [*]
    DELIVERY_FAILED --> [*]
```

### 8.4 Vacancy

```mermaid
stateDiagram-v2
    [*] --> RECOVERY: patient cancel, more than 20 min left
    [*] --> CLOSED_LATE: patient cancel, 20 min or less
    [*] --> REVIEW: patient moved away
    REVIEW --> RECOVERY: staff release to waitlist
    REVIEW --> PUBLIC: publish now / overdue
    RECOVERY --> PUBLIC: no eligible candidate
    RECOVERY --> FILLED: offer accepted
    PUBLIC --> FILLED: booked by public or staff
    RECOVERY --> UNFILLED: start reached
    PUBLIC --> UNFILLED: start reached
    RECOVERY --> REVOKED: absence
    REVIEW --> REVOKED: absence
    PUBLIC --> REVOKED: absence
```

### 8.5 Auth session (built)

```mermaid
stateDiagram-v2
    direction LR
    [*] --> ACTIVE: sign-in
    ACTIVE --> ACTIVE: refresh (token rotated)
    ACTIVE --> REVOKED: logout / refresh token reused / admin
    ACTIVE --> EXPIRED: 30 days after sign-in
    REVOKED --> [*]
    EXPIRED --> [*]
```

## 9. Data model (main tables)

```mermaid
erDiagram
    CLINIC ||--o{ USER_ACCOUNT : has
    USER_ACCOUNT ||--o{ AUTH_SESSION : "signs in as"
    AUTH_SESSION ||--o{ REFRESH_TOKEN : rotates
    USER_ACCOUNT ||--o| PATIENT : is
    USER_ACCOUNT ||--o| DOCTOR : is
    DOCTOR ||--o{ SCHEDULE_RULE : publishes
    DOCTOR ||--o{ SLOT : offers
    SLOT ||--o{ RESERVATION : "held by"
    SLOT ||--o{ APPOINTMENT : "booked as"
    PATIENT ||--o{ APPOINTMENT : attends
    PATIENT ||--o{ WAIT_ENTRY : joins
    SLOT ||--o{ VACANCY : "reopens as"
    VACANCY ||--o{ OFFER : "offered via"
    WAIT_ENTRY ||--o{ OFFER : receives
    DOCTOR ||--o{ ABSENCE : takes
    ABSENCE ||--o{ DISRUPTION_CASE : creates
    CLINIC ||--o{ DECISION_EVENT : audits
    CLINIC ||--o{ OUTBOX_JOB : queues
```

The full DDL is `backend/src/main/resources/db/migration/V1__baseline.sql`; this change adds `V3__jwt_sessions.sql`. Key invariants are database constraints, not only Java checks: an exclusion constraint stops two active slots for one doctor overlapping, a partial unique index allows one active reservation per slot, and one disruption case per source visit.
