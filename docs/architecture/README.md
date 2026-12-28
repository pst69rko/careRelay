# CareRelay architecture

This folder is the engineering design of CareRelay 2.0. Diagrams are Mermaid, so GitHub renders them and they are reviewed in the same pull request as the code they describe.

| Document | What it answers |
|---|---|
| [01-hld.md](01-hld.md) | High-level design: system context, containers, module map, deployment, quality attributes, cross-cutting concerns |
| [02-lld.md](02-lld.md) | Low-level design: class diagrams per module, sequence diagrams (sign-in, booking, cancellation recovery, doctor absence), state machines, data model |
| [03-security.md](03-security.md) | Spring Security with OAuth2 resource server and JWT: token design, refresh rotation, CSRF, roles, threats |
| [04-design-patterns.md](04-design-patterns.md) | Each design pattern, the feature that needs it, and the class that implements it |
| [05-engineering-concepts.md](05-engineering-concepts.md) | Spring and engineering concepts used, with where to find them in the code |
| [06-whatsapp-go-live.md](06-whatsapp-go-live.md) | Steps, settings, cost and rules for sending real WhatsApp messages |
| [07-hospital.md](07-hospital.md) | The hospital version: registration with doctors, cancelled times, three statuses, messages, switches |
| [adr/](adr/) | Architecture Decision Records: the big choices, their alternatives and their trade-offs |

**Status.** Everything in P0 (BR01-BR09) and P1 (BR10: walk-ins, live updates, policy simulation, sandbox email, replacement proposals) is built and tested (T01-T09), and so is the clinic-first version (T10-T14, ADR 0010-0013) and the hospital version (T15-T17, ADR 0014-0016). Each module section in the LLD starts with an **As built** paragraph naming the real classes; where an early diagram uses a slightly different name, the paragraph is authoritative.

The product rules themselves (features F01-F49, tests T01-T09, state tables) live in the build spec, `CareRelay-2.0-Complete-Build-Spec.pdf`. These documents explain *how* the software meets them.

Spring Modulith also generates component diagrams from the code itself: run `./mvnw test -Dtest=ModularityTest` and open `backend/target/spring-modulith-docs/`.
