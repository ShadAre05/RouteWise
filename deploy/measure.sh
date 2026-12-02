#!/usr/bin/env bash
# Collects the container metrics for docs/containerization.md (section 9). Run on the server from the project folder:
#   bash deploy/measure.sh | tee metrics.txt
# It rebuilds the image without cache (build time), starts the stack from scratch with an EMPTY database
# (cold start) - so run it on a test machine or accept that the data volume is recreated. NOT for the live server.
set -euo pipefail
cd "$(dirname "$0")/.."
now() { date +%s.%N; }

echo "== 1. image sizes"
docker image ls --format 'table {{.Repository}}:{{.Tag}}\t{{.Size}}' | grep -E 'routewise|postgis|postgres|caddy|osrm|REPOSITORY' || true

echo; echo "== 2. build time, no cache"
t0=$(now); docker compose build --no-cache api >/dev/null; t1=$(now)
printf 'build without cache: %.0f s\n' "$(echo "$t1 - $t0" | bc)"
t0=$(now); docker compose build api >/dev/null; t1=$(now)
printf 'rebuild, nothing changed (layer cache): %.0f s\n' "$(echo "$t1 - $t0" | bc)"

echo; echo "== 3. layers of the API image"
docker history --format 'table {{.Size}}\t{{.CreatedBy}}' routewise-backend:"${IMAGE_TAG:-1.0}" | cut -c1-110

echo; echo "== 4. cold start of the whole stack (down -v, up -d until api is healthy)"
docker compose down -v >/dev/null 2>&1
t0=$(now); docker compose up -d >/dev/null
until [ "$(docker inspect -f '{{.State.Health.Status}}' "$(docker compose ps -q api)" 2>/dev/null)" = healthy ]; do sleep 1; done
t1=$(now); printf 'cold start until the API is healthy: %.0f s\n' "$(echo "$t1 - $t0" | bc)"
sleep 20

echo; echo "== 5. resource use at rest"
docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}\t{{.MemPerc}}'

echo; echo "== 6. restart of the API (graceful stop)"
t0=$(now); docker compose restart api >/dev/null; t1=$(now)
printf 'api restart: %.1f s\n' "$(echo "$t1 - $t0" | bc)"
docker inspect -f 'exit code of the previous run is not kept; restarts so far: {{.RestartCount}}' "$(docker compose ps -q api)"
