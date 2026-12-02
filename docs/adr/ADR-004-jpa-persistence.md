# ADR-004 · Spring Data JPA with Hibernate

**Status:** Accepted (D06/E20). Supersedes Spring JDBC as the default from the initial foundation commit `e64d9ad`.

**Date:** 3 December 2026. **Evidence:** Requester-reported agreement from Ahmed, Sama and Basmala (E21). The brief fixes Java/Spring Boot and requires a relational database and migrations. It does not select a particular repository library.

## Context and options

| Option | Trade-off |
|---|---|
| Continue direct Spring JDBC | Explicit SQL and predictable mapping/locking. More hand-written repository code and consistent transaction discipline still required. |
| Spring Data JPA/Hibernate | Standard repository and transaction integration, mapping and pessimistic lock API. Hidden SQL, flush order, lazy loading, and query count require deliberate design and PostgreSQL tests. |
| Hybrid JPA plus direct JDBC as default | Tailored SQL for exceptional operations, but separate APIs and persistence-context coordination increase complexity. It also obscures ownership and transaction rules. |

## Decision and consequences

Adopt Boot-managed JPA/Hibernate. Retain the JDBC driver and transitive infrastructure used by Hibernate and Flyway. A business native query or direct JDBC exception requires measured justification and team approval. Tests may instrument PostgreSQL directly. Flyway owns SQL schema changes. Hibernate validates mappings on startup and Open Session in View is disabled. Keep persistence classes and repository interfaces internal. Scope flushes and DB locks to explicit application service transactions. Use migrations, database constraints and PostgreSQL integration tests to validate correctness and measure performance.

Sources: brief §3.4 (p. 10), [database foundation](../phase2/database-foundation.md), [Spring Boot schema initialization](https://docs.spring.io/spring-boot/how-to/data-initialization.html). Pending: approval for any future exceptions, first business migration review and performance evidence.
