#!/bin/sh
set -eu

app="$1"
registry_name="$(printf '%s' "$app" | tr '[:lower:]' '[:upper:]')"
instance="$(curl -fsS --max-time 3 -H 'Accept: application/json' \
  "${EUREKA_SERVER_URL}apps/${registry_name}/${app}:${HOSTNAME}")"
health_url="$(printf '%s' "$instance" | jq -er '.instance | select(.status == "UP") | .healthCheckUrl')"
curl -fsS --max-time 3 "$health_url" | jq -e '.status == "UP"' > /dev/null
