# ADR 0015: The administrator chooses who is asked

- Status: Accepted, 2026-12-28

## Context
The recovery engine offers a cancelled time to the first eligible person by itself. Pratik wants the hospital administrator to cancel, see the time as cancelled, choose a person from that doctor's waiting list, and have it scheduled only when that person says yes on WhatsApp.

## Decision
- `RECOVERY_MODE=STAFF` is the default; `AUTOMATIC` keeps the engine choosing. The policy simulation still compares policies with the same engine.
- `StaffRefillService` only replaces the choice. The reservation, the reply, the deadline worker and the listeners are the same code that automatic recovery uses, so there is one way for an offer to end.
- While somebody has the question, the time is reserved for them and nobody else can be asked. The administrator can take the question back.
- The question waits up to two hours (`staff-offer-window`) and never past the start. No answer or a question taken back can be asked again. A no is final for that time; a partial unique index enforces it.
- The person may be asked even if the time is outside the hours they gave. The list says so and the administrator decides.
- When nobody is left to ask, the time becomes free for everyone.

## Consequences
- A freed time depends on someone at the desk. The home page and the front desk show how many are waiting to be filled.
- "The doctor is not available" closes the time, because nobody can be seen in it. `CancelReason` holds this rule next to each reason.
