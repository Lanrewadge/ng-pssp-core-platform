# ADR-0004: Events are published through a transactional outbox

- Status: Accepted
- Date: 2026-12-23

## Context

Writing to the database and publishing to Kafka cannot be atomic. A crash between the two either loses an event or announces a change that never committed.

## Decision

Every state change writes its event to an `outbox` table in the same transaction. A relay publishes the outbox to Kafka and marks rows sent. Consumers keep an `inbox` of processed `event_id`s.

## Consequences

Events may be delivered more than once and slightly late, but they are never lost and never invented.
