#!/usr/bin/env bash
set -euo pipefail

REPO="pumpupai/pumpup"
VERSION="${PUMPUP_VERSION:-latest}"
TARGET_DIR="${PUMPUP_DIR:-./pumpup}"

require_cmd() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "Error: '$1' is required but not installed." >&2
    exit 1
  fi
}

require_cmd curl
require_cmd tar
require_cmd openssl
require_cmd docker

if ! docker compose version >/dev/null 2>&1; then
  echo "Error: Docker Compose v2 ('docker compose') is required." >&2
  exit 1
fi

if command -v sha256sum >/dev/null 2>&1; then
  sha256_verify() { (cd "$1" && grep 'pumpup-docker.tar.gz' checksums.txt | sha256sum -c - >/dev/null); }
elif command -v shasum >/dev/null 2>&1; then
  sha256_verify() { (cd "$1" && grep 'pumpup-docker.tar.gz' checksums.txt | shasum -a 256 -c - >/dev/null); }
else
  echo "Error: 'sha256sum' or 'shasum' is required to verify downloads." >&2
  exit 1
fi

if [ "$VERSION" = "latest" ]; then
  BASE_URL="https://github.com/${REPO}/releases/latest/download"
else
  TAG="v${VERSION#v}"
  BASE_URL="https://github.com/${REPO}/releases/download/${TAG}"
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "Downloading Pump Up Docker bundle (${VERSION})..."
curl -fsSL "${BASE_URL}/pumpup-docker.tar.gz" -o "${TMP_DIR}/pumpup-docker.tar.gz"
curl -fsSL "${BASE_URL}/checksums.txt" -o "${TMP_DIR}/checksums.txt"

echo "Verifying checksum..."
sha256_verify "$TMP_DIR"

mkdir -p "${TMP_DIR}/extracted" "${TARGET_DIR}/caddy"
tar -xzf "${TMP_DIR}/pumpup-docker.tar.gz" -C "${TMP_DIR}/extracted"

# Refresh managed deployment files; never overwrite user-owned config.
for f in docker-compose.yml docker-compose.caddy.yml pumpup.example.yaml README.md caddy/Caddyfile; do
  cp "${TMP_DIR}/extracted/${f}" "${TARGET_DIR}/${f}"
done

if [ ! -f "${TARGET_DIR}/users.yaml" ]; then
  cp "${TMP_DIR}/extracted/users.yaml" "${TARGET_DIR}/users.yaml"
fi

FIRST_INSTALL=0
if [ ! -f "${TARGET_DIR}/pumpup.yaml" ]; then
  FIRST_INSTALL=1
  KEY="$(openssl rand -base64 96 | tr -d '\n')"
  sed "s|local-encryption-key: \".*\"|local-encryption-key: \"${KEY}\"|" \
    "${TMP_DIR}/extracted/pumpup.example.yaml" > "${TARGET_DIR}/pumpup.yaml"
  chmod 600 "${TARGET_DIR}/pumpup.yaml"
fi

echo ""
if [ "$FIRST_INSTALL" -eq 1 ]; then
  echo "Pump Up installed in ${TARGET_DIR}"
  echo "A fresh MongoDB encryption key was written to ${TARGET_DIR}/pumpup.yaml — back it up separately from MongoDB backups."
  echo ""
  echo "Next steps:"
  echo "  1. Edit ${TARGET_DIR}/pumpup.yaml and set app.llm.api-key"
  echo "  2. cd ${TARGET_DIR} && docker compose up -d"
  echo "  3. Open http://localhost:8080 (demo login: admin@pumpup.local / password)"
else
  echo "Pump Up deployment files updated in ${TARGET_DIR} (existing pumpup.yaml and users.yaml kept)."
  echo ""
  echo "To pull the latest images and restart:"
  echo "  cd ${TARGET_DIR} && docker compose pull && docker pull pumpupai/pumpup-sandbox:latest && docker compose up -d"
fi
