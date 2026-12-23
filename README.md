# NG PSSP Core Platform

[![contracts](https://github.com/Lanrewadge/ng-pssp-core-platform/actions/workflows/contracts.yml/badge.svg)](https://github.com/Lanrewadge/ng-pssp-core-platform/actions/workflows/contracts.yml)
[![infrastructure](https://github.com/Lanrewadge/ng-pssp-core-platform/actions/workflows/infrastructure.yml/badge.svg)](https://github.com/Lanrewadge/ng-pssp-core-platform/actions/workflows/infrastructure.yml)
[![security-scan](https://github.com/Lanrewadge/ng-pssp-core-platform/actions/workflows/security-scan.yml/badge.svg)](https://github.com/Lanrewadge/ng-pssp-core-platform/actions/workflows/security-scan.yml)

A Payment Solution Service Provider (PSSP) core for the Nigerian market: merchants send payment instructions, the platform routes them to banks, follows each payment to a final, provable outcome, and never charges a customer twice.

It is the first of six repositories in one payments ecosystem:

| Repository | Role |
|---|---|
| **ng-pssp-core-platform** | Merchant payments: initiation, routing, lifecycle, reconciliation (this repo) |
| ng-switching-processing-engine | Interbank switching and settlement |
| ng-mmo-wallet-platform | Mobile money wallets and double-entry ledger |
| ng-ptsp-terminal-platform | POS terminal management and transaction capture |
| ng-ptsa-aggregation-platform | Terminal transaction aggregation and routing |
| ng-financial-intelligence-platform | Routing, risk and agent intelligence (recommends only, see [ADR-0010](docs/adr/0010-intelligence-policy-execution.md)) |

## Status

`v0.1` in progress.

| Step | Scope | State |
|---|---|---|
| 1 | Contracts, local infrastructure, Azure test environment, CI | ✅ |
| 2 | merchant-service + Keycloak merchant clients | 🔜 |
| 3 | payment-service: idempotency, state machine, payment events | |
| 4 | mock-bank with behaviour profiles and signed callbacks | |
| 5 | orchestration-service: routing policy and circuit breakers | |
| 6 | Temporal `PaymentWorkflow`: UNKNOWN resolution and failover | |
| 7 | Outbox relay to Kafka, consumer inbox | |
| 8 | api-gateway | |
| 9 | Financial correctness suite, load baseline, `v0.1.0` | |

## Architecture

```mermaid
flowchart LR
    M[Merchant] -->|OAuth2 client credentials| GW[api-gateway<br/>Go]
    GW --> PS[payment-service<br/>Java]
    PS -->|gRPC merchant.v1| MS[merchant-service<br/>Java]
    PS -->|gRPC routing.v1| OS[orchestration-service<br/>Go]
    PS -->|PaymentWorkflow| T[(Temporal)]
    PS -->|submit / status enquiry| BA[mock-bank A]
    PS -->|submit / status enquiry| BB[mock-bank B]
    BA -. signed callback .-> PS
    BB -. signed callback .-> PS
    PS -->|outbox relay| K[(Kafka)]
    K --> OS
    KC[Keycloak] -.-> GW

    PS --- PDB[(payment_db)]
    MS --- MDB[(merchant_db)]
    OS --- ODB[(orchestration_db)]
    BA --- BDB[(mockbank_db)]
```

### Payment lifecycle

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> PENDING
    PENDING --> ROUTED
    PENDING --> FAILED: no eligible provider
    PENDING --> CANCELLED
    ROUTED --> SUBMITTED
    ROUTED --> CANCELLED
    SUBMITTED --> SUCCEEDED
    SUBMITTED --> DECLINED
    SUBMITTED --> UNKNOWN: timeout or ambiguous reply
    UNKNOWN --> SUCCEEDED: status enquiry / signed callback
    UNKNOWN --> FAILED: bank confirms not processed
    UNKNOWN --> RECONCILIATION_REQUIRED: unresolved after 24h
    SUCCEEDED --> [*]
    DECLINED --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

A timeout never becomes a failure and never triggers a retry at another bank. Only the same bank can say what happened ([ADR-0006](docs/adr/0006-timeouts-become-unknown.md)).

## Contracts

Everything services exchange is defined in [`contracts/`](contracts) before any code:

| Contract | File |
|---|---|
| Public REST API (OpenAPI 3.1) | [`contracts/openapi/payments.v1.yaml`](contracts/openapi/payments.v1.yaml) |
| Events (AsyncAPI 3.0 + JSON Schema 2020-12) | [`contracts/asyncapi/payments.v1.yaml`](contracts/asyncapi/payments.v1.yaml), [`contracts/event-schemas/`](contracts/event-schemas) |
| Internal gRPC | [`merchant.v1`](contracts/protobuf/pssp/merchant/v1/merchant.proto), [`routing.v1`](contracts/protobuf/pssp/routing/v1/routing.proto) |
| Error codes | [`contracts/error-codes/errors.yaml`](contracts/error-codes/errors.yaml) |
| Currencies and minor units | [`contracts/registry/currencies.yaml`](contracts/registry/currencies.yaml) |

Money is always integer minor units with a currency code ([ADR-0007](docs/adr/0007-integer-minor-units.md)).

## Run locally

Needs Docker.

```bash
make up              # Postgres 19, Kafka 4.4 (KRaft), Temporal, Keycloak 26.8
make contracts-lint  # Spectral + buf
make down
```

| Service | Address |
|---|---|
| Postgres | `localhost:5432` (one database per service) |
| Kafka | `localhost:29092` |
| Temporal UI | http://localhost:8233 |
| Keycloak | http://localhost:8180 (realm `pssp`) |

Get a merchant token:

```bash
curl -s -u merchant-demo-a:merchant-demo-a-local-only -d grant_type=client_credentials \
  http://localhost:8180/realms/pssp/protocol/openid-connect/token
```

`*-local-only` values exist only for this local stack.

## Test on Azure

Smoke tests run on real Azure infrastructure that is created for the run and destroyed afterwards ([ADR-0011](docs/adr/0011-azure-test-environment.md)).

```bash
az login
export AZURE_SUBSCRIPTION_ID=<test subscription>
make azure-test      # create, check, destroy
make azure-keep      # create and check, leave running
make azure-destroy
```

```mermaid
flowchart LR
    R[Test runner] -->|authorised IP only| API[AKS 1.37 API]
    R -->|authorised IP only| KV[Key Vault]
    subgraph AKS[AKS: Azure CNI overlay + Cilium]
      KF[Kafka 4.4]
      TP[Temporal]
      KC[Keycloak]
      J[db-init / smoke jobs]
    end
    KV -->|CSI driver, files only| AKS
    AKS -->|egress IP only, TLS| PG[(PostgreSQL Flexible 18)]
```

What a run proves:

- each service role reaches only its own database, over TLS, and plaintext connections are refused
- Key Vault secrets reach pods through the CSI driver
- Kafka topics exist with the right partitions, and a produce and consume round trip works
- the Temporal namespace is registered
- each merchant client gets a token with its `merchant_code`, the `pssp-api` audience and the payment scopes; a wrong secret is rejected

Secrets are generated by Terraform as ephemeral values and written only to Key Vault and Postgres, never to Terraform state. A run costs well under one US dollar.

## Repository layout

```text
contracts/             OpenAPI, AsyncAPI, JSON Schemas, protobuf, error codes, currency registry
docs/adr/              architecture decision records
infrastructure/local/  Postgres init and Keycloak realm for Docker Compose
infrastructure/azure/  Terraform for the ephemeral Azure test environment
infrastructure/k8s/    workloads and smoke checks for AKS
scripts/               pinned tool installer, Azure test runner
services/              service code (from step 2)
```

## Security

See [SECURITY.md](SECURITY.md).
