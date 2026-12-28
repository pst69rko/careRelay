# ADR 0016: Visit reports are stored in PostgreSQL

- Status: Accepted, 2026-12-28

## Context
Past visits show their reports: PDF files and photos, up to 10 MB. They are health data, so access must follow the same rules as the visit, and a deleted visit must not leave files behind.

## Options
1. Object storage with signed links. Best for large volumes, but a second system to secure, back up and delete from, and a link works for whoever has it.
2. Files on the server's disk. Lost with the container, and invisible to a second instance.
3. A `bytea` column.

## Decision
Option 3 for now. Row security (ADR 0010), transactions and backups cover the files without new parts. `STORAGE EXTERNAL` skips a useless second compression, and lists never read the content column.

The type is decided from the first bytes of the file (`FileKind`), never from its name or what the browser says. Downloads carry `nosniff` and a fixed content type, go through the bearer token, and each opening is in the audit trail. A visit takes at most 20 files.

## Consequences
- The database grows by the size of the files. Past some tens of gigabytes, move the content to object storage behind `ReportFileService`; nothing else reads it.
- There is no virus scan. Add one before real patients.
