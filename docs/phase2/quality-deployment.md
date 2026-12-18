# Quality attributes and deployment comparison

This is the Phase 2 one-page analysis for the local mock system. The architecture is a modular Spring Boot process with PostgreSQL ownership by module, real provider adapters and an optional RabbitMQ overlay for durable Notifications and explicit Reconciliation requests. See ADRs 001–006.

| Attribute | Evidence and consequence |
|---|---|
| Performance | On the original integration candidate the strict completion clock observed 4,927 database commits inside the target minute. The wallet's shared fee-account row was the measured hot lock. The first safe lock change raised that to 6,001. Three clean RabbitMQ/outbox repeats observed 6,019, 6,029 and 5,999 commits in the target window; the mean is 100.261/s, but consistent compliance is not established. Evolved five-minute measurements are recorded in the strict report. The HTTP boundary is separate from the commit boundary. |
| Availability | Provider failures are isolated by adapter and a bounded status inquiry policy. TopUpNet accepts and later calls back. Unknown outcomes retain funds until authenticated definitive evidence. RabbitMQ can stop while committed outbox events persist. Once restored, delivery resumes. Its failure delays SMS/Push and reconciliation, while Payment commits remain durable. |
| Modifiability | Each new biller supplies an Integration adapter and catalog/configuration. BillerAdapterRouter binds codes. ElectroCo V2 changed only its Integration package, mock, tests and configuration. The payments state machine and ledger remain provider-neutral. V19 and its outbox add a new operational dependency when the broker profile is enabled. |

## Local deployment versus cloud options

| Choice | Cost shape | Scaling | Main risks and controls |
|---|---|---|---|
| Team laptop with Docker Compose | Existing computer plus electricity, no cloud bill. Hours and availability depend on that host. | One host. Larger pools need memory and PostgreSQL headroom. | Power, sleep and local disk are single points of failure. Use durable volumes, backups, a health check and a tested rollback. This is the course target. |
| Single rented virtual machine running Compose | Recurring VM and storage charges. Team manages PostgreSQL, TLS and backups. | Increase VM resources first. Multiple app replicas require a shared database, broker and consistent secrets. | OS patches, network exposure, backup restore and VM failure are team obligations. Host the mock billers privately. |
| Managed containers with managed PostgreSQL and RabbitMQ | Per-resource charges for compute, storage, database and broker. Several services may cost more than a small VM. | Independent app and worker replicas with managed database limits. | Vendor lock-in, network and credential configuration, migration rollout and support constraints. Exactly-once external delivery is still unsupported. |

No cloud service was provisioned or priced. The Student Brief requires a comparison, and actual choice would need region, traffic and budget. The repository's deployment workflow lives in independent PR #51. Its review and main-branch run are still required before claiming a successful local auto-deployment. Local rollback keeps the V19 schema, appends only compatible migrations, restores a previously tested image and health-checks it. It never deletes an active database volume.
