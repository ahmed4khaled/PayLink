# Eight-minute demo recording run sheet

Run `python scripts/demo.py` after `.\mvnw.cmd -B clean verify` on a machine with Docker Desktop. Record the terminal and the PR checks page. The script uses a unique disposable Compose project with RabbitMQ and PostgreSQL and prints elapsed seconds. It waits 120 seconds for the signed TopUpNet callback. No production identity or credential appears in the recording. Let the command reach its final assertion and press Enter to clean its own volumes.

| Video time | What to show | Evidence to narrate |
|---|---|---|
| 0:00–0:45 | Repository, README two commands, the V2 mock profile guard. | Student Brief scope and default ElectroCo V1. |
| 0:45–1:45 | CLI starts the private Compose stack and all health checks. | PostgreSQL V19, RabbitMQ, API and four mocks. |
| 1:45–3:10 | Registered customer, card funding, ElectroCo quote/payment/replay. | One reference, completed status, HOLD and CAPTURE, 897.50 EGP available. |
| 3:10–5:30 | TopUpNet quote/payment and the 120-second wait. | Held funds stay reserved until the signed failed callback, then FAILED → REFUNDED and HOLD/RELEASE. |
| 5:30–6:15 | Final balance, movement and two notification deliveries. | Available returns to 897.50 EGP and held returns to zero. |
| 6:15–7:30 | CI checks on the exact PR #56 SHA. If PR #51 has been reviewed and merged, show a *real* main-branch local deploy run and health/rollback record. | Say explicitly when a deployment has not run. A PR check is not a deployment. |
| 7:30–8:00 | Close with the strict completion metric, review gates and demo cleanup. | Point to the evidence and avoid showing private benchmark credentials. |

The CLI step ordering depends on image build time. Capture a rehearsal first, then trim idle startup footage without deleting test output. The academic video must be recorded from actual terminal and CI screens. This file is a run sheet, not a recorded video.
