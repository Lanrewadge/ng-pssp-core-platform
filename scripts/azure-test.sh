#!/usr/bin/env bash
# Provisions the Azure test environment, deploys merchant-service, payment-service and the simulated banks, runs the smoke checks, then destroys everything (KEEP=1 skips the destroy).
set -euo pipefail

: "${AZURE_SUBSCRIPTION_ID:?set AZURE_SUBSCRIPTION_ID to the test subscription}"
KEEP="${KEEP:-0}"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
"$ROOT/scripts/tools.sh" >/dev/null
TF="$ROOT/.local/bin/terraform"
K="$ROOT/.local/bin/kubectl"
TFDIR="$ROOT/infrastructure/azure/test-env"
K8S="$ROOT/infrastructure/k8s/test-env"
STATE="$ROOT/.local/azure"
mkdir -p "$STATE" "$ROOT/.local/tf-plugin-cache"
printf 'plugin_cache_dir = "%s"\n' "$ROOT/.local/tf-plugin-cache" >"$ROOT/.local/terraformrc"
export TF_CLI_CONFIG_FILE="$ROOT/.local/terraformrc"
export ARM_SUBSCRIPTION_ID="$AZURE_SUBSCRIPTION_ID"
export KUBECONFIG="$STATE/kubeconfig"
tf() { "$TF" -chdir="$TFDIR" "$@"; }
log() { printf '\n== %s ==\n' "$*"; }

az account set --subscription "$AZURE_SUBSCRIPTION_ID"
RUNNER_IP="$(curl -fsS --retry 3 https://api.ipify.org)"
TFVARS=(-var "runner_ip=$RUNNER_IP")
START=$(date +%s)

teardown() {
  local rc=$?
  if [[ "$KEEP" == 1 ]]; then
    log "KEEP=1: environment left running, destroy with: KEEP=0 $0 destroy"
    return
  fi
  log "destroying"
  if ! tf destroy -auto-approve -no-color -input=false "${TFVARS[@]}" >"$STATE/destroy.log" 2>&1; then
    rg="$(tf output -raw resource_group_name 2>/dev/null || true)"
    echo "terraform destroy failed (see $STATE/destroy.log)"
    [[ -n "$rg" ]] && az group delete --name "$rg" --yes --no-wait && echo "deleting $rg via az"
  fi
  echo "elapsed $(( ($(date +%s) - START) / 60 )) min"
  exit "$rc"
}

retry() { local n; for n in 1 2 3 4 5; do "$@" && return 0; echo "attempt $n failed, retrying" >&2; sleep $((n * 10)); done; return 1; }
retry tf init -no-color -input=false -reconfigure -backend-config="path=$STATE/terraform.tfstate" >/dev/null

if [[ "${1:-}" == destroy ]]; then
  KEEP=0
  trap teardown EXIT
  exit 0
fi
trap teardown EXIT

log "provisioning AKS, Postgres, Key Vault and the container registry"
applied=0
for n in 1 2 3; do
  if tf apply -auto-approve -no-color -input=false "${TFVARS[@]}" >"$STATE/apply.log" 2>&1; then applied=1; break; fi
  grep -A15 "Error" "$STATE/apply.log" | head -40
  echo "apply attempt $n failed, retrying"
done
[[ "$applied" == 1 ]] || exit 1
grep -E "Creation complete|^Apply complete" "$STATE/apply.log" | sed 's/\[id=.*//'
out() { tf output -raw "$1"; }
RG="$(out resource_group_name)"
az aks get-credentials --resource-group "$RG" --name "$(out aks_name)" --admin --file "$KUBECONFIG" --overwrite-existing --only-show-errors

log "building merchant-service, payment-service and mock-bank in the registry"
TAG="$(git -C "$ROOT" rev-parse --short HEAD)-$(date +%s)"
declare -A IMAGE BUILD_PID
for svc in merchant-service payment-service mock-bank; do
  IMAGE[$svc]="$(out acr_login_server)/$svc:$TAG"
  retry az acr build --registry "$(out acr_name)" --image "${IMAGE[$svc]#*/}" --file "$ROOT/services/$svc/Dockerfile" \
    --only-show-errors "$ROOT" >"$STATE/acr-build-$svc.log" 2>&1 &
  BUILD_PID[$svc]=$!
done
# deploy <image> <manifest> <deployment>...
deploy() {
  local svc=$1 manifest=$2 d
  shift 2
  log "deploying $*"
  if ! wait "${BUILD_PID[$svc]}"; then tail -40 "$STATE/acr-build-$svc.log"; exit 1; fi
  sed "s|__IMAGE__|${IMAGE[$svc]}|" "$K8S/$manifest" | "$K" apply -f -
  for d in "$@"; do
    if ! "$K" -n pssp rollout status "deployment/$d" --timeout=10m; then
      "$K" -n pssp logs "deployment/$d" --tail=60 || true
      exit 1
    fi
  done
}

log "deploying infrastructure workloads"
retry "$K" apply -f "$K8S/namespace.yaml"
sed -e "s/__IDENTITY_CLIENT_ID__/$(out kv_identity_client_id)/" \
  -e "s/__KEY_VAULT_NAME__/$(out key_vault_name)/" \
  -e "s/__TENANT_ID__/$(out tenant_id)/" "$K8S/secretproviderclass.tmpl.yaml" | "$K" apply -f -
"$K" -n pssp create configmap pssp-infra --from-literal=PGHOST="$(out postgres_fqdn)" \
  --from-literal=PGADMIN="$(out postgres_admin_login)" --dry-run=client -o yaml | "$K" apply -f -
"$K" -n pssp create configmap keycloak-realm --from-file=realm-pssp.json="$ROOT/infrastructure/local/keycloak/realm-pssp.json" \
  --dry-run=client -o yaml | "$K" apply -f -
retry "$K" apply -f "$K8S/db-init.yaml" -f "$K8S/kafka.yaml" -f "$K8S/temporal.yaml" -f "$K8S/keycloak.yaml"

wait_job() {
  if ! "$K" -n pssp wait --for=condition=complete "job/$1" --timeout="$2"; then
    "$K" -n pssp describe "job/$1" | tail -20
    "$K" -n pssp logs "job/$1" --tail=50 || true
    return 1
  fi
}
wait_job db-init 10m
"$K" -n pssp rollout status statefulset/kafka --timeout=10m
wait_job kafka-topics 5m
"$K" -n pssp rollout status deployment/temporal --timeout=10m
"$K" -n pssp rollout status deployment/keycloak --timeout=15m

"$K" -n pssp create configmap merchant-proto --from-file="$ROOT/contracts/protobuf/pssp/merchant/v1/merchant.proto" \
  --dry-run=client -o yaml | "$K" apply -f -
deploy merchant-service merchant-service.yaml merchant-service
deploy payment-service payment-service.yaml payment-service
deploy mock-bank mock-bank.yaml bank-a bank-b

log "smoke checks"
FAILED=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1"; FAILED=1; }

for j in postgres-check keycloak-check merchant-check payment-check mockbank-check; do
  "$K" apply -f "$K8S/smoke/$j.yaml" >/dev/null
  name="smoke-${j%-check}"
  for _ in $(seq 1 90); do
    st="$("$K" -n pssp get "job/$name" -o jsonpath='{.status.succeeded}/{.status.failed}' || true)"
    [[ "$st" == 1/* || "$st" == */1 ]] && break
    sleep 5
  done
  [[ "$st" == 1/* ]] || FAILED=1
  out="$("$K" -n pssp logs "job/$name" --all-containers=true 2>/dev/null || true)"
  grep -E '^(PASS|FAIL)' <<<"$out" || fail "$name produced no results"
  grep -q '^FAIL' <<<"$out" && FAILED=1
done

kt() { "$K" -n pssp exec kafka-0 -- /opt/kafka/bin/"$@"; }
for t in payments.payment-events.v1 payments.provider-outcomes.v1; do
  desc="$(kt kafka-topics.sh --bootstrap-server localhost:9092 --describe --topic "$t" 2>/dev/null || true)"
  [[ "$desc" == *"PartitionCount: 6"* ]] && pass "topic $t exists with 6 partitions" || fail "topic $t missing or wrong partitions"
done
kt kafka-topics.sh --bootstrap-server localhost:9092 --create --if-not-exists --topic smoke.roundtrip --partitions 1 --replication-factor 1 >/dev/null
msg="smoke-$(date +%s)"
echo "$msg" | "$K" -n pssp exec -i kafka-0 -- /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic smoke.roundtrip >/dev/null
got="$(kt kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic smoke.roundtrip --from-beginning --max-messages 1 --timeout-ms 30000 2>/dev/null || true)"
[[ "$got" == "$msg" ]] && pass "Kafka 4.4 produce and consume round trip" || fail "Kafka round trip returned '$got'"

ns="$("$K" -n pssp exec deploy/temporal -- temporal operator namespace describe --namespace pssp --address 127.0.0.1:7233 2>/dev/null || true)"
[[ "$ns" == *"NamespaceInfo.Name"*pssp* ]] && pass "Temporal namespace pssp is registered" || fail "Temporal namespace pssp not found"

raw="$("$K" get --raw /version 2>/dev/null || true)"
ver="$(grep -o '"gitVersion": *"[^"]*"' <<<"$raw" | grep -o 'v[0-9.]*' || true)"
[[ "$ver" == v1.37.* ]] && pass "AKS runs Kubernetes $ver" || fail "unexpected Kubernetes version $ver"

log "result"
if [[ "$FAILED" == 0 ]]; then echo "ALL CHECKS PASSED"; else echo "SOME CHECKS FAILED"; exit 1; fi
