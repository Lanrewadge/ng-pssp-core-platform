# ADR-0012: Each merchant is a Keycloak client owned by merchant-service

- Status: Accepted
- Date: 2026-12-29

## Context

Merchants call the API with OAuth 2.0 client credentials. Onboarding, suspension and reactivation must change who can get a token, and payments must be refused for a suspended merchant even while an older token is still valid.

## Decision

- merchant-service creates one confidential Keycloak client per merchant through the Keycloak admin API. Its own service account holds only `manage-clients`, `view-clients` and `query-clients`, and its token carries the `kc-admin-api` audience that Keycloak 26.8 requires.
- A merchant's identity is its client id: `merchant-` followed by the merchant code in lower case with `_` as `-` (`ACME_PAY` → `merchant-acme-pay`). Codes are upper case letters, digits and `_`, so the mapping is one to one. Services read it from the token's `azp` claim. Keycloak 26.8 lets only `manage-realm` admins add claim mappers to a client; giving merchant-service that role would be far wider than it needs.
- Merchant tokens carry the `pssp-api` audience and the payment scopes. The client secret is returned once in the create response (`Cache-Control: no-store`) and is never stored or logged by merchant-service.
- merchant-service's database is the source of truth for status. The client is enabled only while the merchant is `ACTIVE`; each status change updates Keycloak at once, and a reconciler repairs any drift every 30 seconds.
- Payment admission does not rely on token expiry: `CheckPaymentEligibility` reads the current status, so a suspended merchant is refused immediately.
- The database enforces the lifecycle (`PENDING → ACTIVE`, `ACTIVE ⇄ SUSPENDED`) with a trigger and records every change, with reason and acting client, in an append-only history table.
- Internal callers use the `pssp-internal` audience and realm roles in a `roles` claim: `operator` for the admin API, `pssp-service` for gRPC. No client uses Keycloak's deprecated full-scope mode; roles reach tokens only through explicit scope mappings.

## Consequences

Keycloak and the database can briefly disagree after a partial failure; the reconciler closes the gap, and eligibility checks never depend on Keycloak. If the database insert fails after the client is created, the client is deleted. `manage-clients` still covers every client in the realm, so merchant-service credentials are treated as privileged; per-client admin permissions and secret rotation are later work.
