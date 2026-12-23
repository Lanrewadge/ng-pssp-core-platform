# ADR-0007: Money is integer minor units with an explicit currency

- Status: Accepted
- Date: 2026-12-23

## Context

Floating point cannot represent most decimal amounts exactly, and an amount without a currency is meaningless.

## Decision

Amounts are `int64` minor units (kobo for NGN) everywhere: API, database (`BIGINT`), events. Every amount travels with an ISO 4217 code. Exponents come from `contracts/registry/currencies.yaml`.

## Consequences

Display formatting happens only at the edges. Conversions need explicit rounding rules.
