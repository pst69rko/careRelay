# Decisions and assumptions

Copied from section 22 of the CareRelay 2.0 Complete Build Spec (v1.0, 2026-12-17) as the build plan asks. Keep it current: when the product owner confirms or changes an item, edit it here in the same pull request as the code.

## Decided by the product owner

| ID | Decision |
|---|---|
| DEC-1 (D4) | Every waitlist entry, NEW or EARLIER, must name a specific doctor. Visit length comes from the slot: EARLIER copies doctor and duration from the original visit; NEW matches any duration from that doctor. durationMinutes is not in the POST /waitlist body. A patient whose specialty search is empty is asked to pick a doctor before joining. |

## Assumptions (first-version guesses; build as written, confirm later)

The first five are the open questions that most affect behaviour and tests.

| ID | Assumption used | Question to confirm / alternative |
|---|---|---|
| A-01 | A REVIEW vacancy (slot freed by a move) is due 30 minutes after creation, or at the booking cutoff if sooner; if still unreviewed the worker releases it to PUBLIC and logs an overdue task. Staff release goes to the waitlist (RECOVERY) by default, or "publish now". | Is a 30-minute deadline with automatic public release acceptable? (decision log D5, open) |
| A-02 | Near-term new capacity (added hours or lifted blocks within 7 days, not nightly day-28 generation) goes to the waiting list first as a NEW_CAPACITY vacancy. Placed in P1 (F48), behind a feature flag; P0 publishes new capacity straight to search. | Keep in P0 or defer to P1? 7-day window right? (D6, open) |
| A-03 | NEW and EARLIER entries for the same doctor form one shared queue ordered by joined_at then id. | Should EARLIER (already booked) patients rank separately from NEW? (Q1, open) |
| A-04 | Daily limit: at most 2 offers per patient per IST calendar date, across all entries, counting PENDING, ACCEPTED, DECLINED and EXPIRED offers (inbox and call). REVOKED and DELIVERY_FAILED do not count (the patient had no real chance to reply). | Do expired offers count toward the limit? (Q2/D8, open) |
| A-05 | Exactly 3 minutes left still gets an offer; skip only when strictly under 3 minutes. | Is exactly 3 minutes enough? (Q3, open) |
| A-06 | A vacancy table with its own states (Section 7.5) records each reusable opening and attribution. | Proposed in D1; adopt. |
| A-07 | A single provider cancellation is a one-slot absence (BOOKED → DISRUPTED → MOVED / CANCELLED_PROVIDER). The cancel endpoint accepts patient reason codes only. | Proposed in D2; adopt. |
| A-08 | CHECKED_IN exits: LEFT_UNSEEN (new terminal state), CANCELLED_PROVIDER (staff), and undo to BOOKED before end. Never closed automatically. | Proposed in D3; state names are guesses. |
| A-09 | Each demo workspace is its own clinic row; clinic_id is the tenant key carried everywhere. | Separate workspace table needed? |
| A-10 | Location table; doctor default location required; optional per-rule override; location copied onto each slot. Rooms out of scope. | Proposed in D7; adopt. |
| A-11 | Reason codes: patient cancel PATIENT_UNWELL, PATIENT_CONFLICT, PATIENT_OTHER; absence DOCTOR_LEAVE, DOCTOR_SICK, PROVIDER_CANCEL, CLINIC_CLOSURE; call outcomes REACHED_ACCEPTED, REACHED_DECLINED, NO_ANSWER, LEFT_MESSAGE, WRONG_NUMBER. | Final code lists. |
| A-12 | A visit is "overdue" on the board when still CHECKED_IN or IN_PROGRESS 60 minutes after scheduled end, or at clinic close. | Threshold. |
| A-13 | Wait entry statuses ACTIVE, FULFILLED, WITHDRAWN, EXPIRED. | Names (Q9). |
| A-14 | Local windows are weekday-based (weekday + local from/to); empty list means any time. | Date-specific windows needed? (Q4) |
| A-15 | Booking reference format CR-XXXX-XX (random, unambiguous characters, unique per clinic). | Format. |
| A-16 | At most one ACTIVE EARLIER entry per visit; a patient may have several entries otherwise. | Q5. |
| A-17 | Nightly generation runs at 00:15 IST. | Time. |
| A-18 | Late cancellation (20 min or less): vacancy CLOSED_LATE, slot returns to AVAILABLE but is unsearchable and unbookable due to the cutoff; staff alert task. | Should staff be able to fill it by phone? |
| A-19 | While a patient has a PENDING offer, creating a normal hold fails (one live reservation rule) with a link to the offer. | Should a new hold auto-decline the offer instead? |
| A-20 | A NEW entry becomes FULFILLED when its offer is accepted or when the patient gets any BOOKED visit with that doctor inside the entry's date range. | Keep entry active after self-booking? |
| A-21 | The next offer window starts at the actual creation instant (worker delay shifts it). | Q6. |
| A-22 | If one patient has several eligible entries for a vacancy, only the earliest-joined one is considered. | Q5. |
| A-23 | After release to PUBLIC, later waitlist joiners do not pull the vacancy back into RECOVERY. | Q7. |
| A-24 | After the cutoff with no taker, the slot stays hidden and the vacancy closes UNFILLED at start. | Q8. |
| A-25 | P1 absence proposals expire after 24 hours, capped at start - 20 min. | Proposal window. |
| A-26 | Extra libraries: React Hook Form + Zod, date-fns-tz, MSW, AssertJ, ArchUnit. | Optional; replace freely. |
| A-27 | ~~Spring Session JDBC for server-side sessions.~~ **Superseded 2026-12-17** by [ADR 0003](architecture/adr/0003-jwt-access-and-refresh-tokens.md): JWT access tokens (15 min) and rotating refresh tokens in an HttpOnly cookie. Pratik asked for OAuth2/JWT as a learning goal. | Closed |

## Gaps in the original spec that the build spec closes

- Vacancy entity and states were missing from the data model (closed by A-06, Section 7.5, DDL).
- Provider cancellation from BOOKED was not in the visit state machine (A-07).
- No exit from CHECKED_IN (A-08).
- Waitlist matching by doctor only (now DECIDED: doctor always required).
- REVIEW slots had no owner or deadline (A-01; owner = admin queue on /admin/vacancies).
- Schedule is tight for the scope: Section 21 keeps the cut order (polish and P1 first, never correctness).

## Implementation notes (Week 1)

- W1-1: Sign-in takes an optional `clinicId` (workspace). Without it, the clinic named by `carerelay.default-clinic-name` is used. Logins are unique per clinic (A-09).
- W1-2: `GET /doctors/{id}/slots?date=` (doctor own / admin) lists every non-retired slot of one doctor on one IST date. Not in the spec's API table; added so the generated schedule is visible in the browser (Week 1 exit criterion). The admin board in a later week can reuse it.
- W1-3: The schedule `PUT` replaces the doctor's whole rule set and the manual (HOLIDAY, MANUAL_BLOCK) exceptions. LEAVE exceptions belong to the absence workflow and are kept as stored.
- W1-4: A role that may never use an endpoint gets 403; a record outside the caller's ownership or clinic gets 404 (never reveal it exists).
- W1-5: Idempotency-Key handling starts in Week 2 with holds; Week 1 writes (register, schedule publish) are protected by unique keys and If-Match instead.
- W1-6: Spring Boot 4.1.3, Java 21, PostgreSQL 17, Node 22, React 19, MUI 9, Vite 8. See README for the full list.
- W1-6: Sign-in is JWT based (ADR 0003). `POST /session` returns `{accessToken, tokenType, expiresIn, expiresAt, me}` and sets the `CR_REFRESH` cookie; `POST /session/refresh` rotates it; `DELETE /session` revokes the session. API calls send `Authorization: Bearer`. CSRF applies only to the two cookie endpoints. Public keys at `GET /.well-known/jwks.json`. Set `JWT_PRIVATE_KEY` (PKCS#8 PEM) in production.

## Implementation notes (Weeks 2-4 and P1, one pull request)

The five open guesses are built with their proposed defaults and are plain settings in `backend/src/main/resources/application.yml` (bound by `CareRelayProperties`), so changing one is a one-line config change:

| Guess | Setting | Default built |
|---|---|---|
| A-01 review deadline | `carerelay.review-deadline` | `30m`, then automatic public release plus a REVIEW_OVERDUE task |
| A-02 near-term capacity to waitlist | `carerelay.features.near-term-capacity-to-waitlist`, `carerelay.near-term-capacity-days` | off (P1), `7` |
| A-03 one shared NEW + EARLIER queue | `carerelay.shared-waitlist-queue` | `true` (false = NEW before EARLIER) |
| A-04 daily offer limit | `carerelay.offers-per-patient-per-day`, `carerelay.expired-offers-count-toward-limit` | `2`, `true` (REVOKED and DELIVERY_FAILED never count) |
| A-05 exactly 3 minutes is enough | `carerelay.min-reply-time` | `3m` (skip only when strictly less) |

- W2-1: `Idempotency-Key` is required on `POST /holds`, `POST /holds/{id}/confirm`, `POST /appointments/{id}/cancel`, `POST /offers/{id}/reply`, `POST /absences`, `POST /proposals/{id}/reply` and `POST /admin/walkins/{id}/assign`; optional elsewhere. A replay carries `Idempotent-Replay: true`. See ADR 0007.
- W2-2: A clinic-side cancellation is never a patient cancellation: `POST /appointments/{id}/cancel` with a provider reason returns 409 `USE_ABSENCE_ENDPOINT`. Provider cancellation goes through Block time (an absence of any length) and a case (A-07).
- W2-3: Cancelling 20 minutes or less before the start does not start recovery: the slot goes back to search and staff get a late-cancel alert (the vacancy is recorded as CLOSED_LATE for the report).
- W2-4: `GET /appointments/{id}` returns `{visit, timeline, serverNow}`; the timeline comes from `decision_event`.
- W2-5: Holds are limited to 10 per patient per 10 minutes (`carerelay.rate-limits.holds-per10m`).
- W3-1: Vacancy status for "released to search" is `PUBLIC` (spec wording "released").
- W3-2: Offer decline first closes the reservation (slot lock), then marks the offer: the same lock order as every other booking write.
- W3-3: Replacement proposals (P1) reserve a time for 24 hours (`carerelay.proposal-ttl`); each proposal in a batch is its own transaction, so one taken time does not stop the rest.
- W4-1: Background workers can be switched off with `carerelay.workers-enabled=false` (tests drive them by hand) or paused from the Ops page (restart drill).
- W4-2: Sandbox email (F47) is off by default (`carerelay.features.email`); when on, it only ever sends to `<login>@sandbox.carerelay.test` addresses.
- W4-3: Demo profile: `GET/POST /demo/clock` (advance, set, reset) and `POST /demo/reset` exist only when `carerelay.demo.enabled=true`; reset is refused for a non-demo clinic.
- W4-4: Policy simulation keeps every run with its parameters and seeds in the `experiment` table (V4 migration), so a result can be reproduced.

## Interface redesign (December 2026)

- UI-1: Colours, type and shapes live in `frontend/src/theme.ts`. Rosewood means a deadline or an action that cannot be undone, and nothing else.
- UI-2: A schedule page shows one day, with a calendar beside it (a pop-up field on phones). Every other date is chosen from a pop-up calendar. Grids of several days were removed as clutter.
- UI-3: Reception's eleven menu entries became five (changed again by HO-6), with tabs inside. All page addresses are unchanged, so old links and inbox messages still work.
- UI-4: Wording for every status and reason is in `frontend/src/words.ts`; raw enum names never reach the screen.
- UI-5: The weekly hours editor uses the existing `PUT /doctors/{id}/schedule` and its preview, with If-Match. New hours start tomorrow or later unless the user picks today. The current rules are ended the day before, and saved holidays are sent back unchanged because the `PUT` replaces the whole set (W1-3).
- UI-6: `GET /slots/days` (patient and reception) counts free times per clinic-local day, under the same rules as `GET /slots`. The search calendar uses it to show which days have times. It is the only API addition.

## Clinic-first version (December 2026)

Asked for by Pratik on 28 December 2026. The clinic side leads; the patient module is unchanged.

| Decision | Who decided |
|---|---|
| Clinics and hospitals ask to join and an admin approves; "receptionist" is now "hospital administrator" | Pratik |
| A WhatsApp number is required to book for a patient; updates go there | Pratik |
| Only a clinic's own administrator books on its behalf | Pratik |
| Patients can still book in the app for now; the role is switched off at go-live and kept ready ([ADR 0013](architecture/adr/0013-patient-app-switch.md)) | Pratik |
| Anyone can search without an account | Our reading of "anyone can do that" |
| The admin who approves is a separate platform administrator, not a clinic's own ([ADR 0012](architecture/adr/0012-clinic-onboarding-and-platform-admin.md)) | Default built |
| 15 minutes to answer an offer on WhatsApp; no offers from 21:00 to 08:00 | Default built, settings in `application.yml` |
| One shared WhatsApp number for all clinics; every message names the clinic | Default built |
| Patients cancel by calling the clinic; a message in their own words becomes a call-back | Default built |
| Bills are records: no online payment and no tax invoice | Default built |

- CF-1: While the administrator types a patient's details the time is not held. It is checked when they press *Book this visit*; if someone else took it, they are told and choose another.
- CF-2: A clinic sees only its own patients. The same person at two clinics has two records.
- CF-3: A doctor sees a patient's visits with that doctor, without bills. The hospital administrator sees all visits and bills of the clinic.
- CF-4: Two patients can share one number (families do). Same name and same number is the same patient.
- CF-5: The reason for a visit is never put in a message.
- CF-6: On the demo, a number ending in 0000 behaves as "not on WhatsApp", to show how the call list takes over.

## Hospital version (December 2026)

Asked for by Pratik on 28 December 2026 with an approved mockup. How it works: [architecture/07-hospital.md](architecture/07-hospital.md).

| Decision | Who decided |
|---|---|
| Multi-specialty hospitals; every doctor is listed before the request is sent | Pratik |
| The administrator starts on a home page; bookings go specialty, doctor, time | Pratik |
| The length of a visit is chosen first; only times that fit are shown | Pratik |
| Three statuses: Scheduled, Completed, Cancelled | Pratik |
| The administrator chooses who is asked about a cancelled time; only a yes on WhatsApp schedules it | Pratik |
| Reminder one hour before; a message when a visit is completed | Pratik |
| Reports on every past visit | Pratik |
| Find a doctor is the patient's home page, with a switch of its own | The home page: Pratik. The separate switch: default built |

Defaults built, not yet confirmed:

- HO-1: "The doctor is not available" closes the time instead of offering it.
- HO-2: The question waits up to two hours, never past the start. No answer can be asked again; a no cannot.
- HO-3: Somebody added to a waiting list at the front desk waits 28 days. Morning is until 13:00, afternoon from 13:00.
- HO-4: Reports are added by the administrator: PDF, JPG or PNG, up to 10 MB. The patient and the doctor of the visit can open them.
- HO-5: "Did not come" is a reason to cancel, offered once the visit has started. No message is sent.
- HO-6: The menu is Home, Front desk, Bookings, Patients, Settings. Freed times and Schedules are now part of Front desk and Bookings; old addresses redirect.
- HO-7: The logo is a green cross. The red cross on white is a protected emblem.

## Database rules (December 2026)

Decided by Pratik on 28 December 2026 after a review of the database. How it works: [ADR 0017](architecture/adr/0017-rules-kept-by-the-database.md).

- DB-1: A saved bill cannot be cancelled. Bills cancelled before this still show as cancelled.
- DB-2: One person can be a patient at several clinics, with a separate record at each.
- DB-3: A patient is on a doctor's waiting list once for any day. Built for new visits and earlier times alike: two entries may not share a day.
- DB-4: Audit history cannot be changed or deleted. Default built: the same holds for bills and payments. The reset of a demo clinic is the one exception.
