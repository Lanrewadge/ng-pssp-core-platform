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
| 2 | merchant-service + Keycloak merchant clients | ✅ |
| 3 | payment-service: idempotency, state machine, payment events | ✅ |
| 4 | mock-bank with behaviour profiles and signed callbacks | ✅ |
| 5 | orchestration-service: routing policy and circuit breakers | 🔜 |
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
    MS -.->|provisions merchant clients| KC

    PS --- PDB[(payment_db)]
    MS --- MDB[(merchant_db)]
    OS --- ODB[(orchestration_db)]
    BA --- BDB[(mockbank_db)]
    BB --- BDB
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
| Events (AsyncAPI 3.1 + JSON Schema 2020-12) | [`contracts/asyncapi/payments.v1.yaml`](contracts/asyncapi/payments.v1.yaml), [`contracts/event-schemas/`](contracts/event-schemas) |
| Simulated bank API (OpenAPI 3.1) | [`contracts/openapi/mockbank.v1.yaml`](contracts/openapi/mockbank.v1.yaml) |
| Internal gRPC | [`merchant.v1`](contracts/protobuf/pssp/merchant/v1/merchant.proto), [`routing.v1`](contracts/protobuf/pssp/routing/v1/routing.proto) |
| Error codes | [`contracts/error-codes/errors.yaml`](contracts/error-codes/errors.yaml) |
| Currencies and minor units | [`contracts/registry/currencies.yaml`](contracts/registry/currencies.yaml) |

Money is always integer minor units with a currency code ([ADR-0007](docs/adr/0007-integer-minor-units.md)).

## Run locally

Needs Docker.

```bash
make up              # Postgres 19, Kafka 4.4 (KRaft), Temporal, Keycloak 26.8
docker compose up -d --build --wait merchant-service payment-service bank-a bank-b
make contracts-lint  # Spectral + buf
make down
```

| Service | Address |
|---|---|
| Postgres | `localhost:5432` (one database per service) |
| Kafka | `localhost:29092` |
| Temporal UI | http://localhost:8233 |
| Keycloak | http://localhost:8180 (realm `pssp`) |
| merchant-service | http://localhost:8081 (REST), `localhost:9091` (gRPC `merchant.v1`) |
| payment-service | http://localhost:8082 (the payment API; the api-gateway will front it from step 8) |
| bank-a, bank-b | http://localhost:8091, http://localhost:8092 (simulated banks) |

Get a merchant token:

```bash
curl -s -u merchant-demo-a:merchant-demo-a-local-only -d grant_type=client_credentials \
  http://localhost:8180/realms/pssp/protocol/openid-connect/token
```

### Onboard a merchant

merchant-service creates each merchant as its own Keycloak client (`merchant-<code>`, e.g. `merchant-acme-pay`) and returns the client secret once ([ADR-0012](docs/adr/0012-merchant-identity.md)). The token's `azp` claim identifies the merchant. A merchant starts `PENDING`; its client is enabled only while it is `ACTIVE`.

```bash
OP=$(curl -s -u pssp-operator:pssp-operator-local-only -d grant_type=client_credentials \
  http://localhost:8180/realms/pssp/protocol/openid-connect/token | jq -r .access_token)

curl -s -X POST http://localhost:8081/internal/v1/merchants -H "Authorization: Bearer $OP" -H "Content-Type: application/json" \
  -d '{"merchant_code":"ACME_PAY","legal_name":"Acme Pay Ltd","country_code":"NG","currencies":["NGN"],"payment_methods":["CARD"],"max_amount_minor":5000000}'
curl -s -X POST http://localhost:8081/internal/v1/merchants/ACME_PAY/activate -H "Authorization: Bearer $OP"
```

| Endpoint | Caller |
|---|---|
| `POST /internal/v1/merchants`, `GET /internal/v1/merchants[/{code}]`, `PATCH /internal/v1/merchants/{code}` | operator (realm role `operator`, audience `pssp-internal`) |
| `POST /internal/v1/merchants/{code}/activate`, `/suspend` (reason required), `/reactivate`, `GET .../status-history` | operator |
| `GET /v1/merchants/me` | the merchant itself (its own token) |
| gRPC `MerchantService/GetMerchant`, `CheckPaymentEligibility` | internal services (realm role `pssp-service`, audience `pssp-internal`) |

The database enforces the lifecycle (`PENDING → ACTIVE ⇄ SUSPENDED`) and keeps an append-only status history with the reason and the acting client.

### Make a payment

```bash
TOKEN=$(curl -s -u merchant-demo-a:merchant-demo-a-local-only -d grant_type=client_credentials \
  http://localhost:8180/realms/pssp/protocol/openid-connect/token | jq -r .access_token)

curl -s -X POST http://localhost:8082/v1/payments -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -H "Idempotency-Key: order-1001" \
  -d '{"merchant_reference":"order-1001","amount":1500000,"currency":"NGN","payment_method":"CARD","customer":{"reference":"cust-77"}}'
```

| Endpoint | Behaviour |
|---|---|
| `POST /v1/payments` | `202` and the payment (`PENDING`). The same key and request again returns `200` with the original response and `Idempotent-Replayed: true`; the same key with a different request is `409 IDEMPOTENCY_CONFLICT` |
| `GET /v1/payments/{id}`, `GET /v1/payments/{id}/events` | The payment and its append-only history; another merchant's payment is `404` |
| `POST /v1/payments/{id}/cancel` | Allowed only before the payment is sent to a bank (`PENDING`, `ROUTED`), otherwise `409 INVALID_STATE`; cancelling twice is harmless |
| `GET /v1/currencies` | The currency registry with minor-unit exponents |

Before accepting a payment, payment-service asks merchant-service over gRPC (with its own `pssp-service` token) whether the merchant is active and allowed this currency, method and amount. The database guards the lifecycle and writes each status change's event and outbox message in the same transaction ([ADR-0013](docs/adr/0013-database-owned-payment-state.md)). Banks, routing and the workflow arrive in steps 4 to 6, so payments stay `PENDING` for now.

### Simulated banks

`bank-a` and `bank-b` run the same `mock-bank` image with their own ledger schema, secrets and behaviour profile. Bank B is slower and less reliable ([ADR-0014](docs/adr/0014-simulated-banks.md)). They hold no real money.

Every call is signed with HMAC-SHA256 over the timestamp, method, path and body:

```bash
BODY='{"external_reference":"demo-ref-0001","amount_minor":150000,"currency":"NGN","payment_method":"CARD"}'
TS=$(date +%s)
SIG=$(printf '%s\nPOST\n/v1/debits\n%s' "$TS" "$BODY" | openssl dgst -sha256 -hmac bank-a-client-local-only -hex | sed 's/.* //')
curl -s -X POST http://localhost:8091/v1/debits -H "Content-Type: application/json" \
  -H "X-Bank-Client: payment-service" -H "X-Bank-Timestamp: $TS" -H "X-Bank-Signature: v1=$SIG" -d "$BODY"
```

| Endpoint | Behaviour |
|---|---|
| `POST /v1/debits` | `200` with `SUCCEEDED` or `DECLINED` (`INSUFFICIENT_FUNDS`, `DO_NOT_HONOUR`). The same reference and request returns the stored result; a different request is `409 REFERENCE_CONFLICT`; an outage is `503 BANK_UNAVAILABLE` and records nothing |
| `GET /v1/debits/{external_reference}` | Status enquiry; `404` means the bank never processed it |
| `GET`, `PUT /v1/admin/profile` | Read or replace the behaviour profile (`X-Admin-Token`) |
| `GET /v1/admin/ledger/summary` | Debit counts and totals per currency (`X-Admin-Token`) |

A profile sets the success rate, latency (minimum, median, maximum), the share of requests that hit an outage, outage time windows, the share that time out after the money is taken, the callback delay and the share of callbacks sent twice. Outcomes are seeded by the profile seed and the reference, so tests can repeat them. When `callback_url` is given (allowed hosts only), the result is also sent as a signed callback and retried until delivered.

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
    R -->|az acr build| ACR[Container registry]
    ACR -->|AcrPull| AKS
    subgraph AKS[AKS: Azure CNI overlay + Cilium]
      KF[Kafka 4.4]
      TP[Temporal]
      KC[Keycloak]
      MS[merchant-service]
      PS[payment-service]
      BK[bank-a, bank-b]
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
- each demo merchant gets a token as itself (`azp`), with the `pssp-api` audience and the payment scopes; a wrong secret is rejected
- payment-service, built in the registry, takes payments through real merchant-service and Keycloak: a replay returns the original payment, a changed request with the same key is `409`, five parallel duplicates store one payment, another merchant gets `404`, a merchant suspended after its token was issued is refused at once, and in the database the event history, one outbox message per transition, an unchangeable cancelled payment and a hashed idempotency key are confirmed
- both simulated banks, built in the registry, keep separate append-only ledgers in Azure Postgres: signed debits succeed and replay, a changed request is `409`, unsigned, wrongly signed and stale requests are `401`, ten concurrent requests make one debit, an outage is `503` and the enquiry confirms nothing was taken, a timeout after the debit is resolved by enquiry, callbacks arrive signed and their duplicates share a `notification_id`, and callback hosts outside the allow-list are refused
- merchant-service, built in the registry, onboards a merchant end to end: the secret is returned once, a pending or suspended merchant cannot get tokens, `/v1/merchants/me` works with the new token, gRPC eligibility follows the status (`MERCHANT_SUSPENDED` after suspension), and gRPC rejects callers without the `pssp-service` role

Secrets are generated by Terraform as ephemeral values and written only to Key Vault and Postgres, never to Terraform state. A run costs well under one US dollar.

## Repository layout

```text
contracts/             OpenAPI, AsyncAPI, JSON Schemas, protobuf, error codes, currency registry
docs/adr/              architecture decision records
infrastructure/local/  Postgres init and Keycloak realm for Docker Compose
infrastructure/azure/  Terraform for the ephemeral Azure test environment
infrastructure/k8s/    workloads and smoke checks for AKS
scripts/               pinned tool installer, Azure test runner
services/              merchant-service, payment-service, mock-bank (Java 25, Spring Boot 4.2)
```

## Security

See [SECURITY.md](SECURITY.md).
