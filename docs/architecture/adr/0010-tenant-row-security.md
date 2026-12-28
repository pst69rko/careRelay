# ADR 0010: PostgreSQL row-level security as a second lock between clinics

- Status: Accepted, 2026-12-28

## Context
CareRelay now serves many clinics from one database, and each clinic keeps names, phone numbers, visit reasons and bills. Every query already filters by `clinic_id`, but one forgotten filter would show a clinic another clinic's patients. Options: a database per clinic, a schema per clinic, or shared tables with database-enforced isolation.

## Decision
Shared tables plus row-level security on the 16 tables that hold patient records (V6 migration). `TenantDataSource` decorates the connection pool: when a signed-in clinic user's request takes a connection, it sets `app.clinic_id` and switches to the plain role `carerelay_tenant`; both are reset before the connection goes back. The policy then hides every other clinic's rows, for reads and for writes. Application filters stay, because they give the right 404 and use the indexes.

Background workers, sign-in and public search run without a clinic and see all rows, because they serve every clinic. Public search reads only clinics, doctors, specialties and slots.

## Consequences
- A forgotten `WHERE clinic_id = ...` returns nothing instead of leaking (T12 proves it with an unfiltered query).
- Two short statements are added each time a request takes a connection.
- New tables with patient data must be added to the policy list in a migration.
- Code that runs without a signed-in user is not protected by this lock and must filter for itself.
- Rejected: a database per clinic. It isolates better but makes search across clinics, migrations and cost much harder at this size.
