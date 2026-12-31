# Architecture decision records

| ADR | Decision |
|---|---|
| [0001](0001-java-and-go.md) | Java for money paths, Go for edge and routing |
| [0002](0002-postgres-per-service.md) | One PostgreSQL database per service |
| [0003](0003-kafka-for-events.md) | Apache Kafka for domain events |
| [0004](0004-mandatory-outbox.md) | Events are published through a transactional outbox |
| [0005](0005-single-authoritative-writer.md) | payment-service is the only writer of payment state |
| [0006](0006-timeouts-become-unknown.md) | A provider timeout makes the payment UNKNOWN, not FAILED |
| [0007](0007-integer-minor-units.md) | Money is integer minor units with an explicit currency |
| [0008](0008-no-customer-funds.md) | The PSSP never holds customer funds |
| [0009](0009-temporal-payment-lifecycle.md) | Temporal runs the payment lifecycle |
| [0010](0010-intelligence-policy-execution.md) | Intelligence recommends, policy authorises, services execute |
| [0011](0011-azure-test-environment.md) | Cloud tests run on an ephemeral Azure environment |
| [0012](0012-merchant-identity.md) | Each merchant is a Keycloak client owned by merchant-service |
| [0013](0013-database-owned-payment-state.md) | The database guards payment state and writes events and outbox messages |
| [0014](0014-simulated-banks.md) | Simulated banks behave like real ones, including the awkward cases |
