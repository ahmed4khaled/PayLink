# ADR-001 · Layered modular monolith

**Status:** Accepted in Phase 1 and reaffirmed for Phase 2 (D01–D02).

**Revision:** 3 December 2026. **Evidence:** Phase 1 architecture and requester-reported team agreement (E21). Instructor approval of separate Phase 2 deployment expectations remains pending.

## Context

One Spring Boot application and PostgreSQL database need coherent payment and wallet transactions without making three developers share a global repository/service package.

| Option | Trade-off |
|---|---|
| Feature-organized layered monolith | One deployable and local ACID transactions, with visible feature ownership. Package boundaries need review and eventual enforcement. |
| Horizontal controllers/services/repositories | Easy initial navigation. A payment change spans shared folders and weakens write ownership. |
| Individually deployed services | Independent scale and releases, at the cost of cross-service consistency, infrastructure and network failure modes. |

## Decision and consequences

Deliver the feature-organized monolith first. Use stable public ports, explicit layers and application transaction boundaries. Preserve the working monolith before the broker evolution, and preserve ElectroCo V1 separately before its V2 change. Review module dependencies in PRs. Performance risks include shared DB contention and synchronous provider latency. Availability depends on the one deployment and isolated provider failures. Verify modifiability through stable biller ports, a new-adapter test and a V2 diff. The final quality attribute analysis must be backed with measurements and failure evidence.

Sources: brief §§3.4, 4, Phase 2 item 4 (pp. 10, 12), [Phase 1 architecture](../design/architecture.md), [Phase 2 module contracts](../phase2/module-contracts.md). Pending: final quality analysis and D04 deployment interpretation.

## Accepted implementation decision: credential ownership

**Status:** Accepted for the current project scope (PayLink PR #23 team review, December 2026). This is a team design decision; no TA or instructor approval is claimed.

Accounts retains the existing credential entity, repository, and Argon2id hashing implementation. Extracting credential persistence and hashing into Authentication now would add module and transaction coordination without a current implementation need. Authentication remains a documented business capability, but the current credential write and hashing ownership is Accounts. Revisit ownership only if a concrete authentication implementation requires a change.
