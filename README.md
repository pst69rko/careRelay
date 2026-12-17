# CareRelay

Clinic appointment booking with cancellation recovery. A portfolio build for one fictional outpatient clinic
(Asia/Kolkata), with patient, doctor and reception (admin) roles. All data is made up.

The build follows the *CareRelay 2.0 Complete Build Spec*. Open decisions and assumptions are in
[docs/decisions.md](docs/decisions.md). The engineering design (HLD, LLD, security, design patterns,
concepts and ADRs, with Mermaid diagrams) is in [docs/architecture](docs/architecture/README.md).

## What works so far (Week 1)

- Stateless sign-in with Spring Security's OAuth2 resource server: RS256 JWT access tokens (15 minutes), rotating
  refresh tokens in an HttpOnly cookie with reuse detection, a 5-try login lock, and three roles.
- Patient self-registration (the role is always PATIENT).
- Specialties, locations and doctor profiles, scoped to one clinic (workspace).
- The full PostgreSQL schema (Flyway `V1__baseline.sql`), including the constraints that stop a doctor or a
  patient from being double-booked.
- Weekly hours, breaks and closures turn into 30-minute (or 15 or 60) slots for the next 28 days. Publishing
  uses a version check and is refused if it would remove a held or booked time. Generation runs on publish,
  at start-up and nightly at 00:15 IST, and running it twice changes nothing.
- **Find a time**: search by specialty, doctor and clinic-local day, with the 20-minute booking cutoff.
- **My schedule** (doctor) and **Schedules** (admin): weekly hours and the generated times for each day.

Next: holds, booking, moving and cancelling (Week 2), then the waiting list and recovery (Week 3).

| Find a time | Doctor schedule |
|---|---|
| ![Find a time](docs/screenshots/week1-find.png) | ![My schedule](docs/screenshots/week1-doctor.png) |

## Versions

| Part | Version |
|---|---|
| Java | 21 (LTS) |
| Spring Boot | 4.1.3 (Spring Security 7 OAuth2 resource server, Spring Modulith 2.1, Flyway, springdoc 3.3) |
| PostgreSQL | 17 (Docker image `postgres:17-alpine`) |
| Node | 22 (see `frontend/.nvmrc`) |
| Frontend | React 19, TypeScript 7, Vite 8, MUI 9, TanStack Query 5, React Router 8, Zod 4 |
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
| `reception` | Administrator (reception) |

You can also create a new patient account on the *Create an account* page.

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
| `T01AccessBoundariesTest` | A patient cannot see another patient's visit; nothing leaks across workspaces; a doctor cannot read or change a colleague's schedule; staff actions record the staff identity; registration never accepts a role; a forged or revoked token is refused; login lock works. The staff-assisted *booking* part of T01 comes with holds in Week 2. |
| `T02ScheduleAndSearchTest` | The spec's 3-hour example gives five slots, and publishing twice still gives five. Changing to 60-minute visits over a booked 09:30 is refused and the booking stays. Stale versions get 412. Search respects IST day boundaries, the 20-minute cutoff, booked times and paging. |
| `SlotGeneratorTest` | Splitting, dropped partial intervals, breaks, closures, effective dates, rule validation, idempotence. |
| `TokenLifecycleTest` | Token claims and 15-minute expiry, refresh rotation, reuse detection revoking the session, the two-tab race, logout, CSRF on refresh, disabled accounts, and the public JWK set. |
| `ArchitectureTest` | Module boundaries (ArchUnit). |
| `ModularityTest` | Spring Modulith: no cycles or internal access between modules; writes module diagrams to `target/spring-modulith-docs`. |
| Frontend (Vitest) | IST formatting and grouping; Find screen results, empty state, error retry and sign-in redirect. |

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
`demo`, plus `common` (errors, security, audit, clock). Later weeks add `waitlist`, `disruption`, `delivery`
and `reporting`.

## Troubleshooting

- **`Set CARERELAY_DEMO_PASSWORD`** on start-up: set the variable in the same terminal before `mvnw.cmd`.
- **Port 5432 already in use**: another PostgreSQL is running. Stop it, or change the left side of
  `"5432:5432"` in `infra/compose.yaml` and set `DATABASE_URL=jdbc:postgresql://localhost:<port>/carerelay`.
- **Tests fail with "Could not find a valid Docker environment"**: start Docker Desktop first.
- **`mvnw.cmd` says JAVA_HOME is not set**: reinstall Temurin with *Set JAVA_HOME* ticked, then open a new terminal.
