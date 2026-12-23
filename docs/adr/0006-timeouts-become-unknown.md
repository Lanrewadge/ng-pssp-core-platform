# ADR-0006: A provider timeout makes the payment UNKNOWN, not FAILED

- Status: Accepted
- Date: 2026-12-23

## Context

A bank can debit the customer and then time out. Calling that a failure and retrying elsewhere debits the customer twice.

## Decision

A timeout or ambiguous error after submission moves the payment to `UNKNOWN`. It is resolved only by status enquiry with the same provider (10s, 30s, 1m, then every 5m up to 24h) or a signed callback. After that it becomes `RECONCILIATION_REQUIRED`. Failover to another provider happens only after a definitive "not processed".

## Consequences

Some payments take minutes to settle. No customer is ever charged twice by the platform.
