# ADR 0004: Verify module boundaries with Spring Modulith and ArchUnit

- Status: Accepted, 2026-12-17

## Context
A modular monolith only stays modular if something fails the build when a boundary is crossed. Code review alone misses it.

## Decision
- **Spring Modulith** treats each direct sub-package of `com.carerelay` as a module. `ModularityTest` calls `ApplicationModules.verify()`, which fails on cycles between modules and on access to another module's internal sub-packages. It also writes C4 component diagrams of the real code to `target/spring-modulith-docs`.
- `common` is declared an OPEN module (shared kernel) in `package-info.java`, so its sub-packages (`security`, `error`, `time`) are usable everywhere.
- **ArchUnit** (`ArchitectureTest`) holds the CareRelay-specific rules Modulith does not express: `common` depends on no business module; repositories stay inside their module; only `booking` writes appointments.

## Consequences
- Boundary mistakes show up as a failing test with the exact offending dependency.
- Later, `@ApplicationModuleTest` can boot one module at a time, and Modulith's event publication registry can make domain events durable.
