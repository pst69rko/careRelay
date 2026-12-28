# ADR 0017: Rules kept by the database, not only by the code

- Status: Accepted, 2026-12-28. Extends [ADR 0010](0010-tenant-row-security.md) from the patient tables to every table of a clinic.

## Context
A review of the schema tried to break each rule with plain SQL. Double booking and overlapping visits were refused, but several other rules lived only in Java: a visit could point at another clinic's patient, a patient could wait twice for the same doctor, payments and audit rows could be edited, and sign-in accounts had no lock between clinics. Three frequent lookups by patient had no index. Pratik also decided that a bill cannot be cancelled, that one person may be a patient at several clinics, that nobody is on a doctor's list twice for the same day, and that audit history cannot be deleted.

## Decision
Migration V8 moves these rules into PostgreSQL:

- **Same clinic.** Foreign keys between tables of a clinic use the pair `(id, clinic_id)`. The same person at two clinics is two patient rows, each linked only to its own clinic's visits.
- **One place on a doctor's list per day.** An exclusion constraint on patient, doctor and date range covers active entries, both for a new visit and for an earlier time. Entries for other days or other doctors are fine.
- **Kept forever.** Triggers refuse `UPDATE`, `DELETE` and `TRUNCATE` on `decision_event`, `bill`, `bill_item` and `bill_payment`. A trigger also refuses a payment above what is due. The cancel-bill endpoint and button are gone.
- **Lock between clinics.** Row-level security now covers every table of a clinic. What *Find a doctor* shows (clinics, doctors, places, specialties, hours, times) can be read by everybody and written only by its own clinic.
- **Clean-up.** The hourly job removes ended sign-ins and background jobs finished 30 days ago. It never touches audit history.

## Consequences
- A bill saved by mistake cannot be corrected in the app. If that is needed, the honest form is a correcting entry, not a deletion.
- The reset button of a demo clinic may still delete its made-up history. A real clinic can never be turned into a demo clinic.
- The database owner can remove a trigger. Protection against that person needs a separate owner role or an export elsewhere.
- `clinic_request` has no lock: it is written before the clinic exists, and only a platform administrator reads it.
- A new table fails `T18DatabaseGuardsTest` until it is behind the lock or listed there with a reason.
