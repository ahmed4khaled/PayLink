# ElectroCo V2 contract comparison and implementation gate

**Status: BLOCKED pending an approved V2 signing and wire contract.** This document records repository evidence for PR5. It does not claim that V2 has been implemented or that these details describe ElectroCo's external API.

## Source status

The repository's Phase 2 design documents assign the V2 change to the ElectroCo adapter and identify three differences: renamed fields, amounts represented in piasters, and signed requests. See `docs/design/architecture.md` (ElectroCo integration boundary), `docs/design/modules.md` (provider behavior), `docs/design/design-patterns.md` (Adapter Pattern), and `docs/design/traceability.md` (ElectroCo row). D37 accepts preserving V1 and confining V2 changes to the integration boundary. The currently available internal wire contract is `electroco-v1-contract.md`; it explicitly leaves V2 field names, piaster representation, and signing outside its scope.

No approved V2 endpoint paths, exact field names, integer conversion/rounding rules, canonical bytes, signature algorithm, key source/rotation, signed headers, or mock signature fixture were found in the available contract or decision register. The official provider wire specification is not established by the repository. Callback D33 is a separate proposal and must not be reused as an ElectroCo request-signing contract.

## V1 versus V2 evidence

| Concern | ElectroCo V1 | ElectroCo V2 | Source / status |
|---|---|---|---|
| Transport | REST/JSON | REST/JSON implied by the provider integration requirement | `docs/requirements.md` §2.4; V2 endpoint/method details are unspecified |
| Request/response names | Internal fields and paths are specified by `electroco-v1-contract.md` | Field names change; exact names and response schema absent | `docs/design/architecture.md`, `modules.md`, `design-patterns.md`; exact mapping blocked |
| Amount representation | EGP `Money`, decimal string on V1 wire | Piasters | Design docs; exact integer scale/rounding and range validation absent |
| Request authentication | V1 internal mock has no request signature | Requests are described as signed | Design docs; signature protocol and key handling absent, so implementation is blocked |
| Provider-neutral API | `BillerAdapter` and its inquiry/payment/status records | Must remain the same | `docs/phase2/module-contracts.md`, D37 |
| Correlation/status/evidence | V1 uses stable `ProviderCorrelation`, evidence mapping, and status query | No V2-specific mapping is documented | V1 contract; V2 wire fields and status evidence mapping absent |
| Selection | V1 is a Spring component with `code() == "ElectroCo"` | Version selection mechanism not documented | Current implementation; no approved runtime version-switch policy found |

## Safe implementation boundary

Once the V2 wire/signing decision is approved, implement it as a separate adapter strategy selected through an explicit, validated configuration mechanism outside Payment. Preserve the `BillerAdapter` contract and `Money` precision; convert to integer piasters only at the wire boundary using the approved exact conversion rule. Map submit and status results back to the same correlation and provider-neutral outcomes. A transport or malformed-response failure must remain uncertain, and submission must not be retried automatically.

Do not ship V2 against a production provider until its contract and credentials are approved. A test-only mock may implement an explicitly approved fixture, but a guessed or unsigned substitute would not satisfy the repository's signed-request design requirement. ElectroCo V1 remains the executable baseline and must continue to be selected without ambiguity.

## Decision needed

- **Question:** What exact V2 request/response schema, endpoints, integer piaster conversion constraints, signing algorithm and canonicalization, signed headers, credential source, and deterministic test key/fixture should the adapter and mock use?
- **Evidence:** V2 field changes, piasters, and signed requests are specified only at a high level in the design docs. The V1 contract explicitly excludes those details. D37 confines the change to ElectroCo integration; D33 concerns callback authentication and does not settle request signing.
- **Options:** (1) obtain the provider's approved wire specification and test vector; or (2) approve a PayLink-owned, test-only mock protocol and deterministic signing fixture, with production use disabled until provider approval.
- **Recommendation:** approve option 1 when the official specification is available; otherwise explicitly approve option 2 and identify it as provisional. Do not infer a cryptographic protocol from D33.
- **Implications:** Without canonicalization and key-management decisions, signatures cannot be securely generated or validated. A guessed implementation risks interoperability and authentication failures.
- **Owner / approval:** Basmala owns the provider adapter and mock; provider contract details require team approval and external-provider confirmation where applicable. The security and instructor decision authority should confirm the approved fixture and production boundary.
- **Blocked:** V2 signed request/response adapter, V2 mock, version selection proof, and V2 integration tests. Independent V1 regression, callback receipt behavior, and other provider work can continue on their owning branches.

## Current baseline and security boundary

`ElectroCoV1Adapter` implements inquiry, submit, and status lookup using the provider-neutral `BillerAdapter`. It does not change Payment state. The V1 contract explicitly maps ambiguous submit failures to `UNCERTAIN` and does not retry. Callback receipt persistence is append-only deduplication, not cryptographic authentication; D33/AQ-09 remain unresolved. No callback receipt may be treated as authenticated Payment outcome evidence.
