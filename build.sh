#!/usr/bin/env bash
set -euo pipefail

if ! docker buildx version >/dev/null 2>&1; then
  echo "Для сборки требуется Docker Buildx." >&2
  exit 1
fi

if (( $# > 1 )); then
  echo "Использование: $0 [каталог назначения]" >&2
  exit 1
fi

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR="$ROOT_DIR/backend/extension/target/zeta-wiremock-extension.jar"

docker buildx build \
  -f "$ROOT_DIR/docker/Dockerfile" \
  --target artifact \
  --output "type=local,dest=$ROOT_DIR/backend/extension/target" \
  "$ROOT_DIR"

if (( $# == 1 )); then
  mkdir -p "$1"
  cp "$JAR" "$1/"
fi
