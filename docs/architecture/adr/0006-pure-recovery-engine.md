# ADR 0006: Recovery rules as a pure engine with pluggable strategies

- Status: Accepted, 2026-12-17

## Context
Recovery has many rules (11 eligibility checks, deadline formula, FIFO ranking, release and close conditions), they will change after real use, and the policy simulator must replay past days under different rules.

## Decision
- `RecoveryEngine` is pure Java: records in (`VacancySnapshot`, `EntrySnapshot`, `now`), a sealed `NextStep` out (`MakeOffer`, `ReleaseToPublic`, `AwaitStartThenUnfilled`, `CloseUnfilled`). No Spring, SQL or clock inside.
- Eligibility checks are a chain of `EligibilityRule` objects; ranking and deadlines are `RankingStrategy` and `DeadlineStrategy`.
- `RecoveryCoordinator` (impure) locks rows, builds snapshots, calls the engine and applies the result in one transaction.

## Consequences
- Every rule has table-driven unit tests (spec section 8.5) that run in milliseconds.
- The simulator swaps strategies without touching production code.
- A small mapping layer between rows and snapshots must be kept in sync.
