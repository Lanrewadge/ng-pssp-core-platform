# ADR-0014: Simulated banks behave like real ones, including the awkward cases

- Status: Accepted
- Date: 2026-12-31

## Context

Routing, failover and UNKNOWN resolution (steps 5 and 6) can only be tested against banks that fail the way real ones do: they decline, slow down, go offline, time out after taking the money, and send callbacks late or twice. A bank that always answers `SUCCEEDED` in 10 ms would hide the bugs that matter. Tests also need repeatable outcomes and a way to check that money moved exactly once.

## Decision

- One `mock-bank` image runs as two banks, `bank-a` and `bank-b`, each with its own schema, secrets, reference prefix and behaviour profile. Bank B is slower and less reliable, so the router has a real choice.
- Every request is signed: `v1=` HMAC-SHA256 over `timestamp`, method, path and body with a per-bank client secret, checked in constant time, with a 300-second window. Unsigned, wrongly signed, stale or other clients' requests are `401`.
- The debit is keyed by the caller's `external_reference`. The same reference and request returns the stored result; a different request is `409 REFERENCE_CONFLICT`. An advisory lock makes concurrent duplicates wait, and the ledger is append-only in the database.
- The outcome, decline code, latency, timeout and duplicate callback are drawn from a random generator seeded with the profile seed and the reference, so a test can predict them. Latency is log-normal, clamped to the profile's minimum and maximum.
- Outages (`503 BANK_UNAVAILABLE`, by rate or by time window) record nothing, so a status enquiry returns `404` and the payment can safely go to another bank. A timeout after the debit commits the debit and then holds the reply, so only an enquiry or the callback can tell what happened ([ADR-0006](0006-timeouts-become-unknown.md)).
- Results are also sent as signed callbacks (`timestamp` and body, separate callback secret) to hosts on an allow-list only, retried with backoff and sometimes sent twice with the same `notification_id`.
- An admin token guards the profile and the ledger summary, so tests can change behaviour while running and reconcile totals.

## Consequences

Steps 5, 6 and 9 can test failover, UNKNOWN resolution, callback deduplication and reconciliation against realistic, repeatable failures. The banks hold no real money and are never deployed outside test environments ([ADR-0008](0008-no-customer-funds.md)).
