#!/usr/bin/env bash
# Reads the map data of our own OSRM into the memory cache with a few long routes, so that the first real request after
# a restart is not slow (on the 4 GB server a cold long route takes about 7 s, a warm one under 0.1 s).
# Run after:  docker compose --profile routing up -d (after a reboot the cron file does it)      Usage: bash deploy/osrm/warmup.sh [http://localhost:5000]
set -u
URL="${1:-http://localhost:5000}"
# after a reboot the container needs a moment: wait up to 5 minutes until the engine answers
for _ in $(seq 1 60); do
  curl -s -o /dev/null -m 5 "$URL/route/v1/driving/13.405,52.52;13.41,52.52?overview=false" && break
  sleep 5
done
for route in \
  "13.405,52.52;24.7536,59.437" \
  "25.2797,54.6872;14.4378,50.0755" \
  "11.0767,49.4521;24.1052,56.9496" \
  "10.0,53.55;25.2797,54.6872" \
  "9.5,55.5;19.0,52.2"; do
  for extra in "" "&alternatives=true" "&exclude=toll" "&exclude=ferry" "&exclude=toll,ferry"; do
    curl -s -o /dev/null -m 60 -w "%{http_code} %{time_total}s  $route$extra\n" "$URL/route/v1/driving/$route?overview=false$extra"
  done
done
