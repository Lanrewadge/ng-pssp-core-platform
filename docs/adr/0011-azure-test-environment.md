# ADR-0011: Cloud tests run on an ephemeral Azure environment

- Status: Accepted
- Date: 2026-12-23

## Context

Tests must run on real cloud infrastructure, on a credit-limited Azure test subscription. That subscription only allows some VM sizes in some regions, and the setup must also work for an identity that has only the Contributor role (no role assignments).

## Decision

`scripts/azure-test.sh` creates, in North Europe, AKS 1.37 on `Standard_D4as_v7` nodes, PostgreSQL Flexible Server 18 (the newest the azurerm provider accepts), Key Vault and the infrastructure workloads with Terraform (azurerm 5.x). It runs smoke checks, then destroys everything. Region, size and versions are variables.

The design needs no role assignments:

- The cluster uses its own managed VNet.
- Postgres allows only the cluster's egress IP, with TLS.
- Key Vault uses access policies.
- The AKS API and Key Vault allow only the runner's IP.

The subscription id is passed as an environment variable and never committed.

## Consequences

Each run costs well under a dollar and leaves nothing running. A private network (VNet integration, private endpoints) and Key Vault RBAC need a role that can assign roles; they are noted for the production design.
