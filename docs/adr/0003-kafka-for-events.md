# ADR-0003: Apache Kafka for domain events

- Status: Accepted
- Date: 2026-12-23

## Context

Routing statistics, notifications and later intelligence need a durable, ordered, replayable stream of payment facts.

## Decision

Apache Kafka 4.4 in KRaft mode (no ZooKeeper). Topics are versioned (`payments.payment-events.v1`). The partition key is the payment id. Auto topic creation is off.

## Consequences

Consumers must be idempotent because delivery is at-least-once (see ADR-0004).
