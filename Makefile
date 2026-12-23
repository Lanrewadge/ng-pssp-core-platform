SPECTRAL_IMAGE := stoplight/spectral:6.17.1
BUF_IMAGE := bufbuild/buf:1.76.0

.PHONY: help tools up down logs contracts-lint azure-test azure-keep azure-destroy

help:
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  %-16s %s\n", $$1, $$2}'

tools: ## Download pinned terraform and kubectl into .local/bin
	./scripts/tools.sh

up: ## Start local infrastructure (Postgres, Kafka, Temporal, Keycloak)
	docker compose up -d --wait --wait-timeout 600 postgres kafka temporal keycloak
	docker compose up kafka-init

down: ## Stop local infrastructure and delete its data
	docker compose down -v

logs:
	docker compose logs -f --tail=100

contracts-lint: ## Lint OpenAPI, AsyncAPI and protobuf contracts
	docker run --rm -v "$(CURDIR):/work" -w /work $(SPECTRAL_IMAGE) lint --ruleset .spectral.yaml "contracts/openapi/*.yaml" "contracts/asyncapi/*.yaml"
	docker run --rm -v "$(CURDIR):/work" -w /work/contracts/protobuf $(BUF_IMAGE) lint
	docker run --rm -v "$(CURDIR):/work" -w /work/contracts/protobuf $(BUF_IMAGE) format --diff --exit-code

azure-test: ## Create the Azure test environment, run smoke checks, destroy it (needs AZURE_SUBSCRIPTION_ID)
	./scripts/azure-test.sh

azure-keep: ## Same as azure-test but leave the environment running
	KEEP=1 ./scripts/azure-test.sh

azure-destroy: ## Destroy a kept Azure test environment
	./scripts/azure-test.sh destroy
