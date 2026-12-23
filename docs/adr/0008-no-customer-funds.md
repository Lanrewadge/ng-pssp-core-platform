# ADR-0008: The PSSP never holds customer funds

- Status: Accepted
- Date: 2026-12-23

## Context

Holding funds requires a different licence and makes the platform a custodian.

## Decision

The platform routes instructions between merchants and licensed banks. Money moves bank to bank; the platform records instructions and outcomes only.

## Consequences

No wallet or balance ledger in this repository. Those belong to the MMO platform.
