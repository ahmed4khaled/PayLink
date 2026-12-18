# ElectroCo V2 change boundary

For the Student Brief change request, the comparison is `git diff --name-status ade8168..b792c11`. The later ledger and outbox changes are separate commits. PR #55 commits `6032556` and `487b36a` were reviewed and reapplied with provenance in `d46e233` and `06f83a2`. Integration fix `b792c11` removed competing protocol code, completed the timeouts, signed status requests and kept V1 as default.

```text
M	.env.example
M	docker-compose.yml
A	docs/phase2/basmala-pr5-review.md
A	docs/phase2/electroco-v2-contract.md
M	mocks/electroco-v1/server.py
M	mocks/electroco-v1/test_server.py
A	src/main/java/com/paylink/paylink/integration/electroco/ElectroCoAdapterSelection.java
A	src/main/java/com/paylink/paylink/integration/electroco/ElectroCoRequestSigner.java
M	src/main/java/com/paylink/paylink/integration/electroco/ElectroCoV1Adapter.java
A	src/main/java/com/paylink/paylink/integration/electroco/ElectroCoV2Adapter.java
A	src/main/java/com/paylink/paylink/integration/electroco/ElectroCoV2Money.java
D	src/main/java/com/paylink/paylink/integration/electroco/ElectroCoV2Wire.java
A	src/test/java/com/paylink/paylink/integration/electroco/ElectroCoAdapterSelectionTests.java
A	src/test/java/com/paylink/paylink/integration/electroco/ElectroCoRequestSignerTests.java
A	src/test/java/com/paylink/paylink/integration/electroco/ElectroCoV2AdapterTests.java
M	src/test/java/com/paylink/paylink/integration/electroco/ElectroCoV2IT.java
A	src/test/java/com/paylink/paylink/integration/electroco/ElectroCoV2MoneyTests.java
```

Production Java changes are confined to Integration's ElectroCo package. The other paths are mock, configuration, tests and documentation. No edits to Payment, Wallet, Accounts, Fraud, Fees, Notifications, Reconciliation, migrations or the public API were needed. Run `git diff --exit-code ade8168 b792c11 -- src/main ':!src/main/java/com/paylink/paylink/integration/electroco/**'` to check that boundary.

See the [wire contract](electroco-v2-contract.md). The Java adapter and Python mock exercise exact piaster conversion, signed JSON and status lookup. The adapter fails closed outside the allowed mock profile and rejects production profiles. V1 remains the default. These signatures demonstrate the requested mock protocol only. Provider canonicalization, freshness, replay handling and credential operations still require an external agreement.
