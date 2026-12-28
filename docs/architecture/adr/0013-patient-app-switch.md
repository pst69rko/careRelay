# ADR 0013: The patient app is one switch, not a branch of code

- Status: Accepted, 2026-12-28

## Context
Patients may book in the app for now. At go-live the patient role is switched off, but it must stay ready to come back.

## Decision
One setting, `PATIENT_APP_ENABLED` (`carerelay.features.patient-app`). When it is `false`, patients cannot register, sign in or refresh, and access tokens they already hold are refused. Search stays open to everyone and shows a clinic's phone number instead of a booking button. The web app reads the setting from `GET /public/config`; the server enforces it by itself.

## Consequences
- Nothing is deleted. Setting it to `true` and restarting brings the patient app back with all accounts.
- Both positions are tested on every build (T14 runs with the switch off), so the unused one cannot rot.
