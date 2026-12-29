#!/usr/bin/env bash
# Downloads pinned CLI tools into .local/bin, verifying published SHA-256 checksums.
set -euo pipefail

TERRAFORM_VERSION=1.17.3
KUBECTL_VERSION=v1.38.0
MAVEN_VERSION=3.10.3

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BIN="$ROOT/.local/bin"
mkdir -p "$BIN"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

case "$(uname -m)" in
  x86_64) ARCH=amd64 ;;
  aarch64 | arm64) ARCH=arm64 ;;
  *) echo "unsupported architecture $(uname -m)" >&2; exit 1 ;;
esac
OS="$(uname -s | tr '[:upper:]' '[:lower:]')"

fetch() { curl -fsSL --retry 5 --retry-all-errors -o "$2" "$1"; }

if [[ "$("$BIN/terraform" version -json 2>/dev/null | grep -o '"terraform_version": *"[^"]*"' | grep -o '[0-9][0-9.]*')" != "$TERRAFORM_VERSION" ]]; then
  zip="terraform_${TERRAFORM_VERSION}_${OS}_${ARCH}.zip"
  base="https://releases.hashicorp.com/terraform/${TERRAFORM_VERSION}"
  fetch "$base/$zip" "$TMP/$zip"
  fetch "$base/terraform_${TERRAFORM_VERSION}_SHA256SUMS" "$TMP/sums"
  (cd "$TMP" && grep " $zip\$" sums | sha256sum -c -)
  python3 -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1]).extract("terraform", sys.argv[2])' "$TMP/$zip" "$BIN"
  chmod +x "$BIN/terraform"
fi

if [[ "$("$BIN/kubectl" version --client -o json 2>/dev/null | grep -o '"gitVersion": *"[^"]*"' | grep -o 'v[0-9.]*')" != "$KUBECTL_VERSION" ]]; then
  base="https://dl.k8s.io/release/${KUBECTL_VERSION}/bin/${OS}/${ARCH}"
  fetch "$base/kubectl" "$TMP/kubectl"
  fetch "$base/kubectl.sha256" "$TMP/kubectl.sha256"
  echo "$(cat "$TMP/kubectl.sha256")  $TMP/kubectl" | sha256sum -c -
  install -m 0755 "$TMP/kubectl" "$BIN/kubectl"
fi

if [[ "$("$ROOT/.local/maven/bin/mvn" -v 2>/dev/null | head -1 | grep -o "Maven [0-9.]*" | cut -d" " -f2)" != "$MAVEN_VERSION" ]] && command -v java >/dev/null; then
  tgz="apache-maven-${MAVEN_VERSION}-bin.tar.gz"
  base="https://repo1.maven.org/maven2/org/apache/maven/apache-maven/${MAVEN_VERSION}"
  fetch "$base/$tgz" "$TMP/$tgz"
  fetch "$base/$tgz.sha512" "$TMP/$tgz.sha512"
  echo "$(cut -d" " -f1 "$TMP/$tgz.sha512")  $TMP/$tgz" | sha512sum -c -
  rm -rf "$ROOT/.local/maven" && mkdir -p "$ROOT/.local/maven"
  tar -xzf "$TMP/$tgz" -C "$ROOT/.local/maven" --strip-components=1
  ln -sf "$ROOT/.local/maven/bin/mvn" "$BIN/mvn"
fi

"$BIN/terraform" version | sed -n 1p
"$BIN/kubectl" version --client | sed -n 1p
if [[ -x "$BIN/mvn" ]]; then "$BIN/mvn" -v | sed -n 1p; fi
