# ADR-0001: Java for money paths, Go for edge and routing

- Status: Accepted
- Date: 2026-12-23

## Context

The platform needs strong transactional tooling for money movement and fast, small binaries for the edge and for routing decisions on every payment.

## Decision

payment-service, merchant-service and mock-bank use Java 25 (current LTS) and Spring Boot 4.2. api-gateway and orchestration-service use Go 1.27. Services talk through versioned contracts in `contracts/`, never through shared code.

## Consequences

Two toolchains to maintain and two CI pipelines. Contracts become the only coupling, which is what we want.
