# Local payment demo

Import the collection and environment in this directory. Supply local values
for baseUrl, phoneNumber, password and serviceId. Run Login, Inquiry, Create,
Replay and Lookup in order. Login stores the bearer locally. Keep the populated
environment private. The service UUID comes from authenticated Catalog discovery.

For a fresh funded fixture use a dedicated loopback database named paylink.
Set PAYLINK_POSTMAN_DB_URL, PAYLINK_POSTMAN_DB_USER, PAYLINK_POSTMAN_DB_PASSWORD,
PAYLINK_POSTMAN_PASSWORD and PAYLINK_ENABLE_POSTMAN_FIXTURE=true for the test process.
Run ./mvnw -Dit.test=LocalPostmanFixtureIT failsafe:integration-test failsafe:verify
after test compilation. The fixture prints the generated phone and service UUID.
Remove the opt-in variable after use.

The automated demo runs PaymentRestJourneyIT with real PostgreSQL, AquaCo and
TopUpNet containers and an ElectroCo HTTP fixture. It drives authenticated inquiry,
payment, replay and owner lookup, captures a successful payment, releases a failed
hold and exercises signed callbacks, rollback, lost delivery and recovery races.
