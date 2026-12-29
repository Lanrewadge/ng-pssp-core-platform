# ADR-0011: Cloud tests run on an ephemeral Azure environment

- Status: Accepted
- Date: 2026-12-23 (updated 2026-12-29 for service images)

## Context

Tests must run on real cloud infrastructure, on a credit-limited Azure test subscription. That subscription only allows some VM sizes in some regions.

## Decision

`scripts/azure-test.sh` creates, in North Europe, AKS 1.37 on `Standard_D4as_v7` nodes, PostgreSQL Flexible Server 18 (the newest the azurerm provider accepts), Key Vault, a container registry and the workloads with Terraform (azurerm 5.x). Service images are built inside the registry with `az acr build`, so nothing large is uploaded from the runner. It runs smoke checks, then destroys everything. Region, size and versions are variables.

Access is kept narrow:

- The cluster uses its own managed VNet.
- Postgres allows only the cluster's egress IP, with TLS.
- Key Vault uses access policies; each workload mounts only the secrets it needs.
- The AKS API and Key Vault allow only the runner's IP.
- The only role assignment is `AcrPull` on the registry for the cluster's kubelet identity, so the runner needs a role that can assign roles (Owner or User Access Administrator) on the test subscription.

The subscription id is passed as an environment variable and never committed.

## Consequences

Each run costs well under a dollar and leaves nothing running. A private network (VNet integration, private endpoints) and Key Vault RBAC are noted for the production design.
