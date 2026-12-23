# ADR-0002: One PostgreSQL database per service

- Status: Accepted
- Date: 2026-12-23

## Context

Shared databases let services bypass each other's rules and make schema changes risky.

## Decision

Every service owns one database and one role. No role can connect to another service's database; the Azure smoke test proves this on every run.

## Consequences

Cross-service data flows only through APIs and events. Reporting needs its own read models later.
