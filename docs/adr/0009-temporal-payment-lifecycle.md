# ADR-0009: Temporal runs the payment lifecycle

- Status: Accepted
- Date: 2026-12-23

## Context

A payment waits on banks, timers, callbacks and retries for up to 24 hours. Hand-written schedulers lose this state on restarts.

## Decision

Each payment is a Temporal workflow with id `payment-<id>` (one per payment, deduplicated by Temporal). Callbacks arrive as signals. Activities are idempotent and keyed by payment and attempt.

## Consequences

Workflow code must stay deterministic. A crashed service resumes the payment exactly where it stopped.
