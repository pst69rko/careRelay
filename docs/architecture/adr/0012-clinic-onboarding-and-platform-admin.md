# ADR 0012: Clinics join by request; a platform administrator approves

- Status: Accepted, 2026-12-28

## Context
Clinics and hospitals must be able to ask to join, and somebody must check them before they appear in search. The person asking has no account yet. The administrator of one clinic must not be able to approve another.

## Decision
- A new role, `PLATFORM_ADMIN`, belongs to no clinic (a database `CHECK` enforces it) and can only decide requests and suspend or resume clinics. It cannot open patient records. The first one is created from environment variables at start-up; no screen can create one.
- The applicant gets a private link with 256 random bits. Only its SHA-256 hash is stored, as with refresh tokens, so a copy of the database opens no request.
- `RequestState` is a State pattern: each state says which moves it allows, and a move it does not name is refused. A `version` column stops two decisions on one request.
- Approval creates the clinic, its first location, its specialties and the administrator's account in one transaction. The administrator chooses the password through the private link, so nobody else ever knows it.
- Staff sign in with an email address, which is unique across the platform. Suspending a clinic ends its sessions, removes it from search and stops its messages; no data is deleted.

## Consequences
- Checking a registration number with the authority is still a manual step for the platform administrator.
- If the applicant loses the link, a platform administrator makes a new one.
