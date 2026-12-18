# PayLink Final Demo Guide — eight minutes

The Student Brief expects a real eight-minute recording showing a mock-biller payment, a failed payment being refunded, and the pipeline deploying. This guide is a run sheet; it is not evidence that a video or main deployment has occurred. Do not show credentials, real personal data, raw callback secrets, or private benchmark data.

## Rehearsal and setup

From a clean checkout with Java 27, Docker Desktop, and the Docker daemon available:

1. Run `./mvnw clean verify` (Windows PowerShell: `./mvnw.cmd -B clean verify`).
2. Run `python scripts/demo.py` and let the complete rehearsal finish. The tool creates a unique disposable Compose project, applies migrations, waits for health, and prompts before cleanup.
3. Keep the local terminal readable at 100–125% zoom. Capture the screen and microphone. Use only the synthetic fixture identity printed by the script.
4. Open the exact PR #56 check page separately. Show deployment only if a reviewed main deployment has actually run. A green PR workflow is not a main deployment.

## Timed run sheet

| Time | Action | Narration and observable evidence |
|---|---|---|
| 0:00–0:35 | Introduce PayLink and show the repository README and mock-only V2 selector. | State the modular monolith, mock billers, and that V1 is ElectroCo's default. |
| 0:35–1:30 | Start `python scripts/demo.py`; show PostgreSQL, RabbitMQ, API, and mock health checks. | Explain V19 and the durable work overlay. Do not spend the recording waiting on image builds. |
| 1:30–2:45 | Show customer registration, synthetic card funding, ElectroCo inquiry and accepted payment. | Show amount, fee, total, one payment reference, completed result, and balanced HOLD/CAPTURE. |
| 2:45–3:20 | Repeat the same payment key. | Show the original payment reference and single financial effect. |
| 3:20–5:30 | Submit the normal TopUpNet mock payment and wait for its signed failed callback. | Explain UNKNOWN retains funds until evidence arrives. Show FAILED → REFUNDED and one RELEASE only after definitive refusal. |
| 5:30–6:10 | Show final balance, movement audit and notification delivery. | Explain retryable delivery is separate from the payment transaction. Mention HC-05 regression coverage. |
| 6:10–7:15 | Show exact PR #56 SHA and hosted workflows. | Read the actual run conclusion from GitHub. If no approved main deployment exists, say so plainly. |
| 7:15–7:45 | If a real deployment is available, show health and the documented rollback procedure. | Do not merge, deploy, or switch to main as part of recording without the required human approval. Otherwise use this time for the rollback record and CI evidence. |
| 7:45–8:00 | State the limitations and close the demo stack. | NFR-02 is not repeatably compliant; reconciliation is report-only; V2 is mock-only. Confirm this demo project is removed. |

## Capture checklist

- Record actual terminal/API output and the actual hosted workflow page. Do not splice generated screenshots in place of execution.
- Avoid trimming away error text or test assertions needed to understand the result. A rehearsal can remove idle build time.
- The CLI command performs its own cleanup. Verify its final cleanup message before ending the capture.
- Store the final recording with the course submission privately; it is a human deliverable not present in this repository.
