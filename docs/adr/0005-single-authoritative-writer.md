# ADR-0005: payment-service is the only writer of payment state

- Status: Accepted
- Date: 2026-12-23

## Context

If several services can change a payment's status, conflicting updates and lost transitions follow.

## Decision

Only payment-service changes payment status. Every change is checked against the allowed state machine in the database, increments a version, and appends a row to `payment_events`. Other services ask or react; they never write.

## Consequences

Routing and bank adapters return facts; payment-service decides what those facts mean.
