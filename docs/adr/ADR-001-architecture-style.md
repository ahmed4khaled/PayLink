# ADR-001 · Layered modular monolith

**Status:** Accepted in the Phase 1 design for the architecture style. The Phase 2 package boundaries are proposed for team review.

## Context and problem

PayLink has one Spring Boot application, one PostgreSQL database, and a three-person team. Wallet reservations, payment transitions, and audit records need consistent transaction boundaries. Parallel module work also needs clear ownership.

## Alternatives

| Alternative | Advantages | Disadvantages |
|---|---|---|
| One application grouped by business module, with layers inside each module | One deployment and local transactions. Ownership and change boundaries are visible. | The team must review module imports and shared code. |
| One application grouped entirely by technical layer | Simple initial folder structure and obvious placement by framework role. | Changes spread across shared controller, service, and repository packages. Module ownership is harder to enforce. |
| Independently deployed services | Independent releases and scale. | More deployments, network failures, and cross-service consistency work before the business rules are proven. |

## Decision and consequences

Keep the Phase 1 layered modular monolith and the root package `com.paylink.paylink`. Use one Maven application. Review the proposed module boundaries before business PRs merge. Keep domain rules independent of HTTP and persistence. Extraction of Notification or Reconciliation delivery adapters can be demonstrated without splitting the application into services.

- [Phase 1 architecture](../design/architecture.md)
- [Phase 2 module boundaries](../phase2/module-contracts.md)
