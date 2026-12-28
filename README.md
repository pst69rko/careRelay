# CareRelay

Appointment booking for clinics and hospitals, with cancellation recovery. A hospital administrator books for
patients, and patients hear about their visits on WhatsApp. A portfolio build for India (Asia/Kolkata); all clinics,
people and numbers are made up.

The build follows the *CareRelay 2.0 Complete Build Spec*. Open decisions and assumptions are in
[docs/decisions.md](docs/decisions.md). The engineering design (HLD, LLD, security, design patterns,
concepts and ADRs, with Mermaid diagrams) is in [docs/architecture](docs/architecture/README.md).

## What works

**Anyone, without an account**
- Search by specialty, clinic, hospital or doctor. It forgives typing errors and knows everyday words ("skin docter",
  "bone doctor"). A doctor's result shows the clinic, the specialty and the next free time.
- Ask for a clinic or hospital to join, and follow the request on a private link.

**Platform administrator**
- Approves, declines or asks for more information; an approved clinic gets its own administrator account. Can suspend
  and resume a clinic.

**Hospital administrator** (front desk, patients, to do, schedules, clinic)
- Books, moves and cancels for patients of their own clinic only. A name, a WhatsApp number and the reason for the visit
  are required.
- Each patient's page: upcoming and past visits, why they came, and their bills with payments and what is still due.
- Waiting list by WhatsApp: when a visit is cancelled, the next patient gets *Accept* and *No thanks* buttons and 15
  minutes to answer. Whoever cannot be reached appears on the call list with the text to read out.
- WhatsApp is simulated on a phone inside the app. Sending real messages is a setting:
  [going live with WhatsApp](docs/architecture/06-whatsapp-go-live.md).

**The patient app is one switch.** It is on now. `PATIENT_APP_ENABLED=false` turns it off at go-live: patients can no
longer register or sign in, search stays open, and turning it back on restores everything.

The build spec's P0 (BR01-BR09) and P1 (BR10) also work end to end:

**Patients**
- Find a time, hold it for 5 minutes (countdown from server time), confirm, get a reference like `CR-7K2M-QX`.
- My visits with history; move to another time (the old visit stays booked until the new one is confirmed);
  cancel with a reason; "tell me if an earlier time opens".
- Waiting lists per doctor with date range, weekday time windows, notice and channel (inbox or phone call);
  pause or leave.
- Exclusive offers with a hard deadline: yes books (or moves) at once, no or silence passes it to the next person,
  and a late reply never touches the current appointment.
- A private simulated inbox: confirmations, 24-hour reminders, cancellations, offers, disruption notices,
  replacement proposals (accept or decline).

**Doctors**
- Today's list (start and complete visits), a schedule that shows one day beside a calendar, and time off with a
  preview of the visits it affects.
- Weekly hours: switch days on or off, set periods, breaks and visit length, and choose the first day. The effect on
  published times is shown while editing, and hours that would drop a booked time cannot be published.

**Front desk details**
- Front desk: the day as a time line, one row per doctor, coloured by state; check in, undo, no-show, left unseen;
  book for a patient (both identities recorded).
- Calls: phone offers with their deadline and call outcomes; late-cancel alerts; overdue reviews.
- Freed times: the review queue for times freed by a move (30 minutes, then auto-published) and the recovery state of
  every opening.
- Disruption cases after a doctor absence: rebook (keeps the visit's history), send replacement proposals in bulk,
  or cancel with a recorded follow-up. Lifting an absence is refused while cases are open.
- Walk-in queue, clinic report (utilisation, booking and attended recovery with numerators and denominators,
  attribution, days gained, workload), policy simulation (30 days x 10 seeds, three policies), operations panel
  (job backlog, failures with retry, worker pause, demo clock and data reset), clinic setup.

**Under the hood**
- Recovery engine as pure Java (11-rule eligibility chain, deadline rule, FIFO ranking), driven by an outbox
  worker with leases and retries; the policy simulator replays the same engine.
- Every booking write takes row locks in one fixed order and re-reads the clock after locking; database
  constraints back every invariant. Idempotency keys make retries safe. Live updates over Server-Sent Events.
- The five open guesses (A-01 to A-05) are plain settings in `application.yml`, so changing one is a config change.

| Search | Book for a patient | Patient page |
|---|---|---|
| ![Search](docs/screenshots/30-search.png) | ![Book for a patient](docs/screenshots/31-book-for-patient.png) | ![Patient](docs/screenshots/32-patient.png) |

| WhatsApp offer | Bill | Clinic request |
|---|---|---|
| ![WhatsApp](docs/screenshots/33-whatsapp-offer.png) | ![Bill](docs/screenshots/34-bill.png) | ![Request](docs/screenshots/35-clinic-request.png) |

| Find a time | Hold a time | Exclusive offer |
|---|---|---|
| ![Find](docs/screenshots/02-find.png) | ![Hold](docs/screenshots/03-hold.png) | ![Offer](docs/screenshots/08-offer.png) |

| Front desk | Schedule | Weekly hours |
|---|---|---|
| ![Board](docs/screenshots/12-board.png) | ![Schedule](docs/screenshots/09-schedule.png) | ![Weekly hours](docs/screenshots/10-weekly-hours.png) |

| Time off preview | Policy simulation | Staff booking |
|---|---|---|
| ![Time off](docs/screenshots/11-doctor-block-preview.png) | ![Simulation](docs/screenshots/22-experiments.png) | ![Staff booking](docs/screenshots/24-staff-booked.png) |

## Versions

| Part | Version |
|---|---|
| Java | 21 (LTS) |
| Spring Boot | 4.1.3 (Spring Security 7 OAuth2 resource server, Spring Modulith 2.1, Flyway, springdoc 3.3) |
| PostgreSQL | 17 (Docker image `postgres:17-alpine`) |
| Node | 22 (see `frontend/.nvmrc`) |
| Frontend | React 19, TypeScript 7, Vite 8, MUI 9 (own theme, Marcellus and Hanken Grotesk), TanStack Query 5, React Router 8, Zod 4 |
| Tests | JUnit 5, Testcontainers 2, ArchUnit, Vitest 5, Testing Library, MSW |

## Run it locally on Windows

### 1. Install once

1. **Docker Desktop**: <https://www.docker.com/products/docker-desktop/>. Start it and wait until it says
   *Engine running*. It runs PostgreSQL for you and is needed for the backend tests.
2. **Java 21**: for example Eclipse Temurin 21 from <https://adoptium.net/>. In the installer, tick
   *Set JAVA_HOME*. Check in a new terminal: `java -version` shows 21.
3. **Node.js 22 LTS**: <https://nodejs.org/>. Check: `node -v` shows v22.
4. **Git**: <https://git-scm.com/download/win>.

You do not need to install Maven: the project includes the Maven Wrapper (`mvnw.cmd`).

### 2. Get the code and set a demo password

In PowerShell:

```powershell
git clone https://github.com/pst69rko/careRelay.git
cd careRelay
copy .env.example .env
notepad .env        # set CARERELAY_DEMO_PASSWORD to something with 8+ characters
```

### 3. Start the database

```powershell
docker compose --env-file .env -f infra/compose.yaml up -d db
```

### 4. Start the backend (terminal 1)

```powershell
cd backend
$env:CARERELAY_DEMO_PASSWORD = "the-password-you-put-in-.env"
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev,demo"
```

The first run downloads dependencies, applies the database migrations and seeds the demo clinic. Wait for
`Started CareRelayApplication`. The API is on <http://localhost:8080>, and Swagger UI (dev profile only) on
<http://localhost:8080/swagger-ui.html>.

### 5. Start the frontend (terminal 2)

```powershell
cd frontend
npm ci
npm run dev
```

Open <http://localhost:5173>. Vite forwards `/api` to the backend, so the browser sees one site.

### 6. Sign in

All demo accounts use the password you set in `CARERELAY_DEMO_PASSWORD`.

| Sign-in | Role |
|---|---|
| `P001` to `P100` | Patients |
| `rao` (Dr Rao, General Medicine), `iyer` (Dr Iyer, Dermatology) | Doctors: Mon-Fri 09:00-12:00 (break 10:00-10:30) and 14:00-17:00 |
| `reception` | Hospital administrator of CareRelay Demo Clinic, Pune |
| `admin@sunrise.example` | Hospital administrator of Sunrise Hospital, Pune |
| `admin@greenleaf.example` | Hospital administrator of Green Leaf Skin Clinic, Mumbai |
| `platform@carerelay.example` | Platform administrator, with two requests waiting |

You can also create a new patient account from *Sign in > Create patient account*. A WhatsApp number that ends in 0000
behaves as "not on WhatsApp", to show the call list.

### Stop or reset

```powershell
docker compose -f infra/compose.yaml down        # stop, keep data
docker compose -f infra/compose.yaml down -v     # stop and delete all data (re-seeds on next start)
```

## Tests

```powershell
cd backend
.\mvnw.cmd verify          # needs Docker Desktop running (Testcontainers starts PostgreSQL 17)

cd ..\frontend
npm run typecheck
npm test
```

| Test | What it proves |
|---|---|
| `T01AccessBoundariesTest` | A patient cannot see another patient's visit; nothing leaks across workspaces; a doctor cannot read or change a colleague's schedule; staff actions record the staff identity; registration never accepts a role; a forged or revoked token is refused; login lock works. |
| `T03BookingRaceTest` | 100 patients race for one slot: exactly one 201 and 99 conflicts. Confirm twice with one key: one visit. Same key with a different body: 409. Staff booking records staff and patient (rest of T01). |
| `T04MoveCancelExpiryTest` | Confirming at the exact expiry instant fails; one second earlier works. A move keeps the old visit until confirm. Cancel racing a move: exactly one wins. A failure injected after closing the old visit rolls everything back. |
| `T05VisitStatesTest` | Completion before check-in is 409; the check-in, start, complete path works with the right roles; a premature no-show is refused; an unresolved visit stays unknown. |
| `T06RecoveryScenarioTest` | Replays spec 8.5 minute by minute: A skipped, B's call offer expires, C (EARLIER) accepts at 10:14, 14 days gained, the old slot goes to REVIEW. Plus decline, repeated decline and opt-out variants. |
| `T07AbsenceCasesTest` | Blocking two days with 25 visits: exactly 25 cases, no bookable blocked slot, no offers; repeating changes nothing; lifting with open cases is refused. |
| `T08OutboxAndReportTest` | A worker that dies after claiming a job: the confirmation still appears exactly once. An offer that expired while the worker was down is never delivered. The spec 18 example gives 70% and 55%. |
| `T09WalkInAndLiveTest` | A walk-in stays queued while someone holds the last slot; the live stream opens and the board re-read is authoritative. |
| `T10OnboardingTest` | A clinic asks, is asked back, is approved and signs in; only a platform administrator decides; a decision on an old version is refused; a suspended clinic is shut out. |
| `T11WhatsAppTest` | Booking and cancelling send messages; Accept books once even if delivered twice; no consent or a refused number becomes a call; quiet hours; a webhook without a valid signature is refused. |
| `T12PatientsAndBillsTest` | History, reasons and bills; payments never exceed the total; one clinic can never read another's patients, even with an unfiltered query. |
| `T13SearchTest` | Search by specialty, clinic and doctor, with synonyms and typing errors; suspended clinics are not shown. |
| `T14PatientAppOffTest` | With the switch off, patients cannot register or sign in; the clinic's work and public search go on. |
| `PatientAppSwitchTest` | A patient's token from before the switch-off is refused; a staff token is not. |
| `CloudApiGatewayTest` | The real WhatsApp adapter against a local stand-in server: request format, refusal, retry and circuit breaker. |
| `RecoveryEngineTest` | Pure unit tests of the deadline rule, all eleven eligibility checks and ranking (spec tables D, F, R). |
| `PolicySimulatorTest` | Same seed, same result; waiting-list policies recover more than public release only. |
| `T02ScheduleAndSearchTest` | The spec's 3-hour example gives five slots, and publishing twice still gives five. Changing to 60-minute visits over a booked 09:30 is refused and the booking stays. Stale versions get 412. Search respects IST day boundaries, the 20-minute cutoff, booked times and paging. The free count per day follows clinic-local days. |
| `SlotGeneratorTest` | Splitting, dropped partial intervals, breaks, closures, effective dates, rule validation, idempotence. |
| `TokenLifecycleTest` | Token claims and 15-minute expiry, refresh rotation, reuse detection revoking the session, the two-tab race, logout, CSRF on refresh, disabled accounts, and the public JWK set. |
| `ArchitectureTest` | Module boundaries (ArchUnit): only booking writes visits, the engine is pure, no `Instant.now()` in business code. |
| `ModularityTest` | Spring Modulith: no cycles or internal access between modules; writes module diagrams to `target/spring-modulith-docs`. |
| Frontend (Vitest) | IST formatting and grouping; Find screen; offer page countdown from server time, accept with an Idempotency-Key, ended and refused offers; the calendar; one day per schedule page; weekly hours rules; `useAction` reuses its key on retry. |

## Run everything in Docker (optional)

```powershell
docker compose --env-file .env -f infra/compose.yaml --profile app up --build
```

This builds the React app into the Spring Boot jar (see `infra/Dockerfile`) and serves both on
<http://localhost:8080>.

## Repository layout

```
backend/    Spring Boot service (Maven Wrapper). Flyway migrations in src/main/resources/db/migration
frontend/   React + TypeScript + Vite app
infra/      compose.yaml (PostgreSQL), Dockerfile (one image), render.yaml (deployment blueprint, not deployed)
docs/       architecture/ (HLD, LLD, security, patterns, ADRs), decisions.md (A-01..A-27), screenshots
.github/    CI: backend tests on PostgreSQL, frontend type check, tests and build, Docker image build
```

Backend modules follow the spec (one package each): `identity`, `directory`, `availability`, `booking`,
`waitlist`, `disruption`, `delivery`, `reporting`, `walkin`, `live`, `simulation`, `onboarding`, `discovery`, `patients`,
`billing`, `whatsapp` and `demo`, plus `common` (errors, security, audit, clock, clinic isolation).

## Troubleshooting

- **`Set CARERELAY_DEMO_PASSWORD`** on start-up: set the variable in the same terminal before `mvnw.cmd`.
- **Port 5432 already in use**: another PostgreSQL is running. Stop it, or change the left side of
  `"5432:5432"` in `infra/compose.yaml` and set `DATABASE_URL=jdbc:postgresql://localhost:<port>/carerelay`.
- **Tests fail with "Could not find a valid Docker environment"**: start Docker Desktop first.
- **`mvnw.cmd` says JAVA_HOME is not set**: reinstall Temurin with *Set JAVA_HOME* ticked, then open a new terminal.
