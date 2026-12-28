# The hospital version

What was added on 28 December 2026 for clinics and hospitals with several specialties, and how it works. The decisions are in ADR [0014](adr/0014-longer-visits-by-joining-times.md), [0015](adr/0015-administrator-chooses-who-is-asked.md) and [0016](adr/0016-reports-in-the-database.md).

## From registration to the first booking

A request names the kind (clinic, hospital, multi-specialty hospital), its specialties and every doctor with a registration number. The platform administrator sees the doctors in the request. Approval creates the clinic, its specialties, its doctors and the administrator's account in one transaction. A doctor needs no sign-in to be booked and can get one later. A clinic may have no specialties; its doctors then come first in Bookings.

## A cancelled time

```mermaid
sequenceDiagram
    actor A as Administrator
    participant V as VisitTransitionService
    participant R as StaffRefillService
    participant O as OfferService
    actor P as Patient on WhatsApp
    A->>V: cancel 11:00 (reason)
    V-->>A: shown as Cancelled, vacancy opened (same transaction)
    A->>R: candidates (this doctor's waiting list)
    A->>R: ask Ganesh
    R->>O: reserve the time, write the message to the outbox
    O-->>P: "Can you come?" Yes / No
    alt yes
        P->>O: Yes
        O-->>A: Scheduled (live hint, board re-reads)
    else no, or no answer in time
        P->>O: No
        O-->>A: Cancelled again, choose someone else
    end
```

Only a yes schedules the time. The reservation in between is what stops a second booking of the same time.

## Three statuses

The screens show Scheduled, Completed and Cancelled. `words.ts` maps the stored states to them in one place. The detailed states (checked in, in progress, left unseen, no-show) stay in `VisitState` and the API, because reports and the audit trail use them. `BOOKED` to `COMPLETED` is now one step for the administrator and the doctor, once the visit has started.

| Reason for cancelling | Stored state | Time offered again | Patient told |
|---|---|---|---|
| The patient asked to cancel | `CANCELLED_PATIENT` | yes | yes |
| The doctor is not available | `CANCELLED_PROVIDER` | no, closed | yes |
| Another reason | `CANCELLED_PROVIDER` | yes | yes |
| The patient did not come (after the start) | `NO_SHOW` | only while it is still ahead | no |

## Messages

Booking, cancellation, moving and completion each write a WhatsApp message to the outbox in the same transaction. The reminder is an outbox job due one hour before the start (`reminder-before`); it checks again before sending, so a cancelled visit gets none.

## Switches

| Variable | Default | Effect |
|---|---|---|
| `PATIENT_APP_ENABLED` | `true` | Patients can register, sign in and book |
| `PUBLIC_SEARCH_ENABLED` | `true` | Find a doctor. Separate from the patient role, so either can be off |
| `RECOVERY_MODE` | `STAFF` | `STAFF`: the administrator chooses who is asked. `AUTOMATIC`: the engine does |
