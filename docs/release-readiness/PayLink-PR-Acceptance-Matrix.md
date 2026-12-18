# PayLink PR Acceptance and Consolidation Matrix

**Historical PR inventory snapshot from the first 18 December audit.** The current PR #56 contains the reviewed unique PR #55 commits and architecture/benchmark follow-up. See the [current publication status](PayLink-Final-Release-Readiness-Report.md#current-publication-status). The table preserves earlier head/check facts; the current exact PR #56 SHA and checks are recorded below after publication.

**Refreshed:** 18 December 2026. All listed open PRs were mergeable and had green hosted checks on their listed heads at the refresh time. “Green” does not replace the required teammate review. PR #56 source-fix commit `778bdc399df8521d2fd66d45ef05b07b449169c8` passed all hosted checks on that exact SHA. Active rulesets require one approving review and `Build and Test` for `develop`, with last-push approval and thread resolution; `main` additionally requires code-owner review. The final report-only tip `8b4ddb597ff30bd11505e3e22c18dafae9653249` also passed all ten hosted jobs; the live PR page remains authoritative for later changes.

## Open PRs

| PR | Head → base | Head SHA | Unique contribution / acceptance note | Current disposition recommendation |
|---|---|---|---|---|
| [#43](https://github.com/ahmed4khaled/PayLink/pull/43) | `feature/account-verification-auth-policies` → `develop` | `f48a3b6` | Account verification/authentication policies. 10 hosted checks green; review required. Its content is already an ancestor of #56. | Keep open until consolidation approval; then close only after #56 is reviewed/merged. |
| [#44](https://github.com/ahmed4khaled/PayLink/pull/44) | `feature/payment-lookup` → `develop` | `26750ff` | Owner-scoped payment lookup. 10 checks green; review required; content is in #56. | Same ancestor handling as #43. |
| [#45](https://github.com/ahmed4khaled/PayLink/pull/45) | `feature/ci-quality-gates` → `develop` | `407fdd3` | CI quality gates. Merged 16 Dec 2026. | Already resolved. |
| [#46](https://github.com/ahmed4khaled/PayLink/pull/46) | `feature/card-provider-integration` → `develop` | `1174625` | Secure simulated card top-up. 10 checks green; review required; content is in #56. | Same ancestor handling as #43. |
| [#47](https://github.com/ahmed4khaled/PayLink/pull/47) | `feature/card-provider-integration` → `develop` | `a8e78f2` | Card-provider follow-up. Merged 17 Dec 2026. | Already resolved. |
| [#48](https://github.com/ahmed4khaled/PayLink/pull/48) | `feature/provider-contracts-callbacks` → `develop` | `81b8bd7` | Provider contracts and callback receipts. 10 checks green; review required; content is in #56. | Same ancestor handling as #43. |
| [#49](https://github.com/ahmed4khaled/PayLink/pull/49) | `feature/payment-lifecycle` → `develop` | `24392e8` | Payment lifecycle, dispatch and recovery. 10 checks green; review required; content is in #56. | Same ancestor handling as #43. |
| [#50](https://github.com/ahmed4khaled/PayLink/pull/50) | `feature/catalog-fees-management` → `develop` | `3e4f269` | Catalog discovery and fee administration. 10 checks green; review required; content is in #56. The audited V18 runtime limit extension is in this candidate update. | Same ancestor handling as #43. |
| [#51](https://github.com/ahmed4khaled/PayLink/pull/51) | `feature/continuous-deployment` → `develop` | `cbdd05e` | Independent immutable image publication, local deploy and rollback. Its registry verification now compares the local image config digest with the remote platform child-manifest config digest and records the separate manifest digest. 10 checks green; review required. | Keep separate from #56; independent review and merge approval are still required. |
| [#52](https://github.com/ahmed4khaled/PayLink/pull/52) | `feature/settlement-reconciliation` → `feature/provider-contracts-callbacks` | `ff2fece` | Settlement evidence/import/report foundation. 5 checks green. Its candidate content is already in #56. E13/E14 still prohibit authoritative automatic outcomes. | Same ancestor handling as #43; do not treat green checks as approval of settlement policy. |
| [#53](https://github.com/ahmed4khaled/PayLink/pull/53) | `feature/security-rest-apis` → `develop` | `9bbd4ae` | REST security and account/wallet routes. 10 checks green; review required; content is in #56. | Same ancestor handling as #43. |
| [#54](https://github.com/ahmed4khaled/PayLink/pull/54) | `feature/aquaco-topupnet-integration` → `feature/provider-contracts-callbacks` | `84cbd11` | AquaCo and TopUpNet integrations. 5 checks green; content is in #56. | Same ancestor handling as #43. |
| [#55](https://github.com/ahmed4khaled/PayLink/pull/55) | `feature/electroco-v2-final-integration` → `feature/provider-contracts-callbacks` | `487b36a` | Unique ElectroCo V2 adapter, selector, exact piaster conversion, body-HMAC mock signer, mock behavior, Compose config and tests. Five hosted checks green; no approving review is recorded. It is not an ancestor of #56. Full `verify` is green in hosted CI; PR body also records a previous local run with three unrelated account assertions failing on that branch base. The two commits add V2-contract-blocker documentation and the implementation. | Preserve until the user chooses the integration. Recommended: review both commits, incorporate them into #56 as reviewed commits, prove the integration-only changed-file boundary, then rerun full verification. Keep V2 mock-only. |
| [#56](https://github.com/ahmed4khaled/PayLink/pull/56) | `integration/unified` → `develop` | `8b4ddb5` | Integration spine containing current develop plus 46 earlier commits and the ancestors #43, #44, #46, #48, #49, #50, #52, #53 and #54. All ten hosted jobs pass on this exact report-refresh head; PR remains review-required. It does not contain #55's V2 changes. The PR description records the current verification and blockers. | Recommended consolidation PR after independent review and the user-approved V2 choice. No merge now. |

## Dependency and ancestry conclusions

- PRs #43, #44, #46, #48, #49, #50, #52, #53 and #54 are represented by ancestor commits in #56. Merging them separately after #56 would repeat content; closing them now would be premature because the consolidation is not yet approved or merged.
- PR #55 has two unique commits and is not an ancestor of #56. Its target is the provider-contracts branch, while #56 targets `develop`. Incorporating only the reviewed unique commits avoids importing a second copy of the stacked base. Re-run the integrated suite and confirm the required change-request file boundary after the choice is approved.
- PR #51 is independent release automation. Keep it separate so its review and CI publication/deploy controls remain isolated.
- PRs #45 and #47 are already merged. PRs #40–42 are also already merged and are not consolidation actions.

## Recommended sequence requiring user approval

1. PR #56 head `778bdc3` has green current checks; retain those results with any later source push and re-run them if the head changes.
2. Obtain an independent review of #56 and resolve threads. Review PR #55's code and provisional contract; decide whether to incorporate its two unique commits into #56 or defer V2 as a separate follow-on.
3. If incorporated, run the full verification on that exact combined head and record the ElectroCo-only/module boundary. Do not claim production provider approval from the mock contract.
4. Review and merge #56 and #51 only under the repository's protected-branch rules and only after the user approves. Keep #51 independent.
5. After #56 is merged, close the now-redundant open ancestor PRs (#43, #44, #46, #48, #49, #50, #52, #53, #54) only with user approval. Close #55 only if its unique code is incorporated and accepted.

**No merge or close was performed during this audit.**

## Current publication status

User approval allowed only PR #55's two unique V2 commits to enter PR #56. They were reviewed and consolidated as `d46e233`, `06f83a2` and integration fix `b792c11`; the exact provider-only boundary is in [ElectroCo V2 boundary inventory](../phase2/electroco-v2-boundary.md). The full stack still leaves PR #51 independent. The branch now also includes the authorized RabbitMQ/Transactional Outbox architecture evolution and benchmark-backed safe tuning. Current exact-head status is recorded in the release report. No PR is merged or closed, and no final tag is created.
