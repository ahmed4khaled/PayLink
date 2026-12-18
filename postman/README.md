# Local payment demo

Import `PayLink-Payments.postman_collection.json` and `PayLink-Local.postman_environment.json`.
The collection is executable with Postman Runner or Newman. Run Login, Inquiry,
Create, Replay, and Lookup in order. Inquiry creates a new idempotency key for the
run. The tests assert status, quote, completed mock payment, same-key replay,
payment identity, and completed-only receipt visibility.

For a fresh funded fixture, create a dedicated loopback PostgreSQL database named
`paylink`. The opt-in test fails closed unless the JDBC URL is `localhost` or
`127.0.0.1`, the port is explicit, and the database name is `paylink`. Set
`PAYLINK_ENABLE_POSTMAN_FIXTURE=true`, `PAYLINK_POSTMAN_DB_URL`,
`PAYLINK_POSTMAN_DB_USER`, `PAYLINK_POSTMAN_DB_PASSWORD`, and a private
`PAYLINK_POSTMAN_PASSWORD` of at least 12 characters in the fixture process. On
Windows run `.\mvnw.cmd -B -Dit.test=LocalPostmanFixtureIT failsafe:integration-test failsafe:verify`;
on Linux use `./mvnw` with the same goals. The test creates an account through
the production registration service, creates one local Catalog fixture, and
credits EGP 500 using the existing confirmed card top-up port. The posting and
audit commit through Wallet; no wallet-balance SQL is used. It prints only the
generated phone and service UUID. Remove the opt-in variable after use.

Copy the exported environment to an ignored local file such as
`target/postman/PayLink-Local.private.json`. Fill in `baseUrl`, `phoneNumber`,
`password`, and the fixture `serviceId` there; keep this file private. Execute it
with Newman, for example:

```sh
npm exec --yes --package=newman@6 -- newman run postman/PayLink-Payments.postman_collection.json -e target/postman/PayLink-Local.private.json
```

Do not use a personal/customer account or a shared database. Newman output and
the private environment can contain bearer credentials; do not commit them.

The automated demo runs `PaymentRestJourneyIT` with real PostgreSQL, AquaCo and
TopUpNet containers and an ElectroCo HTTP fixture. It drives authenticated inquiry,
payment, replay, owner lookup, failure/release, signed callbacks, rollback, lost
delivery, and recovery races. The added end-to-end outage case keeps a completed
payment captured after the initial SMS attempt and three retries are exhausted.
