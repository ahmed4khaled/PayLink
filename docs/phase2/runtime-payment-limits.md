# Runtime payment limits

FR-24 requires Admins to change limit values without redeploying. The unified candidate implements this through `LimitConfigurationPort` in the Fraud owner module.

## Persisted configuration

V18 creates the typed singleton `payment_limit_configuration` row at version 1 with the Student Brief §2.6 defaults:

- BASIC daily limit: EGP 5,000.00.
- VERIFIED daily limit: EGP 30,000.00.
- Single-payment range: EGP 5.00–10,000.00, inclusive.

Amounts use `NUMERIC(18,2)`. The API accepts exact decimal strings, rejects zero, negative, excessive precision or out-of-range values, and requires the minimum not exceed the maximum. Monetary limit fields are no longer sourced from immutable application properties; only velocity timing and thresholds remain there.

## Admin API and concurrency

`GET /api/v1/admin/payment-limits` returns the current values and version. `POST` on the same path replaces the typed set using `expectedVersion`. Both routes require a persisted ADMIN role. A stale expected version returns 409. The service locks the singleton row, increments the version, and appends `payment.limits.updated` to Audit in the same transaction. Audit failure rolls the configuration write back.

Payment admission obtains the applicable verification-level snapshot with `SELECT ... FOR SHARE` inside its caller-owned transaction. An Admin update waits for active admissions using the prior coherent snapshot; later admissions see the new version without restart. Failed-payment and existing-payment behavior is not recalculated by configuration updates.

## Evidence

Regression coverage includes Admin-versus-Customer HTTP authorization, stale HTTP updates, competing same-version PostgreSQL updates, atomic rollback on required Audit failure, exact defaults, and a payment admission that applies a newly edited daily limit. Full-suite status is reported in [final release readiness](../release-readiness/PayLink-Final-Release-Readiness-Report.md).
