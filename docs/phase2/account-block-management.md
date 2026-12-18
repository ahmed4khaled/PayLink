# Accounts manual block management

This slice implements the Accounts-owned administrative lifecycle for manual account blocks under D27 and the Accounts responsibilities in FR-21.

`AccountBlockManagementService` supports Support-authorized creation, history, and lifting one selected manual block. It validates the caller's role against the persisted Support account, normalizes timestamps to PostgreSQL microsecond precision, rejects expiry at or before the effective start, and appends an audit fact in the same transaction. A selected block cannot be lifted before its start, lifted twice, or lifted through this operation if it is not manual. Active-block admission evaluation remains on the existing Accounts snapshot port.

V7 adds block creation time, creating/lifting actor references, lift reason, source reference, and a history index. Existing rows remain valid through nullable actor/source fields. `DatabaseSchemaIT` and `AccountPersistenceAdapterIT` exercise clean/upgrade migration, history, role checks, selected lifting, and transactional audit behavior.

Velocity block creation and Payment/Fraud admission integration are documented in the dependent velocity-integration work. PR #43 adds a separate Admin verification service/history, gated off by default pending D15/AQ-02 instructor confirmation. Authentication failed-login state is also separate from both manual and velocity blocks. Existing decision status is maintained in [team-decisions.md](team-decisions.md) and [instructor-clarifications.md](instructor-clarifications.md).
