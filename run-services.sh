#!/bin/sh
set -eu

cd "$(dirname "$0")"
mvn --no-transfer-progress clean verify
if ! docker compose up -d --build --wait --wait-timeout 180; then
  docker compose logs --no-color --tail=100 >&2
  exit 1
fi
docker compose ps
