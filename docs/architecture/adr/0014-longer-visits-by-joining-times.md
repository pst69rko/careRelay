# ADR 0014: A longer visit joins neighbouring times

- Status: Accepted, 2026-12-28

## Context
The length of a visit (half an hour, 1 hour, 1½ hours) is chosen before the time. Until now one visit was one slot, and slots are generated in one length per doctor. Overlap is prevented by a PostgreSQL exclusion constraint on slots, and every booking race is decided by the lock on one slot row (ADR 0005).

## Options
1. Generate slots on the fly from the hours and store visits only. This removes the row that every lock, offer and vacancy points at.
2. A join table from visits to several slots. Each rule about "the slot" becomes a rule about a set.
3. Join the slots: the first one takes the later end, the others are retired and remember which slot they are part of.

## Decision
Option 3. `BookingStore.join` locks the free neighbours in id order, checks that there is no gap, extends the first slot and retires the rest (`joined_into`). `own_end_at` keeps the published end, so releasing the time splits it again exactly. Search finds the starts with enough free time behind them in one SQL query: the free neighbours inside the asked length must add up to exactly that length.

## Consequences
- One visit still has one slot, so holds, moves, offers, the calendar and the exclusion constraint work unchanged.
- A cancelled long visit is offered in its own length first. It is split when it goes back to everyone.
- Slot generation must know joined slots, including one that has already started. A long visit in progress when the generator ran once broke that doctor's calendar; `SlotGeneratorTest.aLongVisitThatIsGoingOnStillCoversItsLaterTimes` guards it.
