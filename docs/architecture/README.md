# CareRelay architecture

This folder is the engineering design of CareRelay 2.0. Diagrams are Mermaid, so GitHub renders them and they are reviewed in the same pull request as the code they describe.

| Document | What it answers |
|---|---|
| [01-hld.md](01-hld.md) | High-level design: system context, containers, module map, deployment, quality attributes, cross-cutting concerns |
| [02-lld.md](02-lld.md) | Low-level design: class diagrams per module, sequence diagrams (sign-in, booking, cancellation recovery, doctor absence), state machines, data model |
| [03-security.md](03-security.md) | Spring Security with OAuth2 resource server and JWT: token design, refresh rotation, CSRF, roles, threats |
| [04-design-patterns.md](04-design-patterns.md) | Each design pattern, the feature that needs it, and the class that implements it |
| [05-engineering-concepts.md](05-engineering-concepts.md) | Spring and engineering concepts used, with where to find them in the code |
| [adr/](adr/) | Architecture Decision Records: the big choices, their alternatives and their trade-offs |

**Status legend.** Every diagram marks what is **built** (merged and tested) and what is **planned** (designed here, built in a later week). Week 1 built identity, directory and availability; this change moved sign-in to JWT and added module verification. Week 2 builds booking, Week 3 waitlist and recovery, Week 4 delivery and reporting.

The product rules themselves (features F01-F49, tests T01-T09, state tables) live in the build spec, `CareRelay-2.0-Complete-Build-Spec.pdf`. These documents explain *how* the software meets them.

Spring Modulith also generates component diagrams from the code itself: run `./mvnw test -Dtest=ModularityTest` and open `backend/target/spring-modulith-docs/`.
