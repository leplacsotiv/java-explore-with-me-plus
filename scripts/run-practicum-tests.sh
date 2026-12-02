#!/bin/sh
# Pinned official artifacts. Use a fresh isolated stack for the raw-gRPC fixture (IDs 1..20).
set -eu
mode="${1:-collection}"
tests_dir="${PRACTICUM_TESTS_DIR:-/tmp/ewm-practicum-stage3}"
revision=5dc61301f3a3b7c9d4dedc2d3e6272c8ccdbdd98
if [ ! -d "$tests_dir/.git" ]; then
  git clone --no-checkout https://git.sourcecraft.dev/practicum/tests-java-plus-graduation.git "$tests_dir"
fi
git -C "$tests_dir" fetch origin ci
git -C "$tests_dir" checkout --detach "$revision"
stuff="$tests_dir/.github/workflows/stuff"
case "$mode" in
  collection|analyze)
    project="${COMPOSE_PROJECT_NAME:-java-explore-with-me-plus}"
    image="$(docker inspect --format '{{.Config.Image}}' "$(docker compose ps -q collector)")"
    execution_mode="$(printf '%s' "$mode" | tr '[:lower:]' '[:upper:]')"
    docker run --rm --network "${project}_default" \
      -v "$stuff/tester-0.0.1.jar:/tester.jar:ro" --entrypoint java "$image" \
      -Xmx192m -XX:ActiveProcessorCount=2 -jar /tester.jar \
      "--tester.execution.mode=$execution_mode" \
      --tester.execution.output.print=true --tester.execution.output.trace-enabled=true \
      --tester.execution.output.file=false --tester.execution.immediate-logging.enabled=true \
      --eureka.client.serviceUrl.defaultZone=http://discovery-server:8761/eureka/ \
      '--tester.kafka.properties.common[bootstrap.servers]=kafka:29092'
    ;;
  postman)
    newman run "$stuff/postman/recommendations/ewm-main-service.json" --delay-request 50 \
      --reporters cli,json --reporter-json-export "${NEWMAN_REPORT:-/tmp/ewm-stage3-newman.json}"
    ;;
  *) printf 'Usage: %s collection|analyze|postman\n' "$0" >&2; exit 2 ;;
esac
