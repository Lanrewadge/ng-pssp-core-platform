# ADR-0013: The database guards payment state and writes events and outbox messages

- Status: Accepted
- Date: 2026-12-30

## Context

A payment's status, its event history and its outbox message must always agree ([ADR-0004](0004-mandatory-outbox.md)). Code paths that change status will multiply: the API, the Temporal workflow, signed callbacks and operator tools. Each one could forget an event or allow a move the lifecycle forbids. Merchants also retry requests, sometimes in parallel, and a retry must never create a second payment.

## Decision

- Triggers on `payments` own the lifecycle. A new payment starts `PENDING`; every update must be an allowed status transition; final statuses (`SUCCEEDED`, `DECLINED`, `FAILED`, `CANCELLED`) and the payment instruction (merchant, amount, currency, method, customer, idempotency hashes) never change; payments are never deleted.
- The same transaction writes one `payment_events` row (append-only, `UNIQUE (payment_id, event_version)`) and one `outbox` row holding the full `payment.status_changed` envelope. The correlation id and reason come from transaction-local settings. The outbox may only be marked published once, and unpublished messages cannot be deleted.
- `PaymentStatus` in Java mirrors the database's transition list; a test checks all 72 status pairs against the database.
- Idempotency: the key and a hash of the parsed request are stored as SHA-256 hashes with `UNIQUE (merchant_id, idempotency_key_hash)`. A transaction-scoped advisory lock on (merchant, key) makes concurrent duplicates wait; they then replay the first payment as it was created (`200`, `Idempotent-Replayed: true`). The same key with a different request is `409 IDEMPOTENCY_CONFLICT`. A cancel is idempotent by state.
- Merchant checks happen before the transaction, over gRPC with payment-service's own token, so no database connection waits on another service.
- `payment_attempts` already enforces one successful attempt per payment and a unique external reference per provider, ready for provider calls.

## Consequences

No application bug can skip an event, reopen a final payment or change an amount. The rules live in SQL as well as Java, which the transition test keeps in step. Outbox payloads are built in SQL, so a contract test validates them against the JSON Schemas.
