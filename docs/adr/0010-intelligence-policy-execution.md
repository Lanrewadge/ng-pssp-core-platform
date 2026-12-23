# ADR-0010: Intelligence recommends, policy authorises, services execute

- Status: Accepted
- Date: 2026-12-23

## Context

Future AI components (routing, risk, agents) must never be able to move money on their own.

## Decision

Three layers. Intelligence produces recommendations with reasons. A deterministic policy layer approves or rejects them against explicit rules and limits. Only execution services act, and only on approved decisions. Every recommendation and decision is recorded.

## Consequences

AI can be added, measured and switched off without changing who is allowed to move money.
