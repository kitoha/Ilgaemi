#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
scenario="${1:-two-sessions}"

if ! command -v node >/dev/null 2>&1; then
  echo "Node.js가 필요해요. Node 24 이상을 설치해 주세요." >&2
  exit 1
fi
node_major="$(node -p 'process.versions.node.split(".")[0]')"
if [ "$node_major" -lt 24 ]; then
  echo "Node $node_major 은(는) 너무 낮아요. Node 24 이상을 설치해 주세요." >&2
  exit 1
fi

if [ ! -d "$root/web/node_modules" ]; then
  if ! command -v pnpm >/dev/null 2>&1; then
    echo "pnpm이 필요해요. 'npm install -g pnpm'으로 설치해 주세요." >&2
    exit 1
  fi
  (cd "$root/web" && pnpm install --frozen-lockfile)
fi

if [ -z "${ILGAEMI_JAR:-}" ] && ! ls "$root"/server/build/libs/*.jar >/dev/null 2>&1; then
  echo "jar가 없어서 먼저 빌드해요 (./gradlew bootJar)..."
  (cd "$root" && ./gradlew bootJar)
fi

exec node "$root/web/e2e/demo.ts" "$scenario"
