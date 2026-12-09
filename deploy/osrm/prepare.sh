#!/usr/bin/env bash
# Prepares the map data for our own OSRM (needed for "no tolls": the public demo server does not support exclude=toll).
# Run on a TEMPORARY server with >= 16 GB RAM and >= 60 GB disk (Ubuntu + Docker), not on the production server:
# extraction of Germany needs far more memory than serving the result. Delete the temporary server afterwards.
#
#   bash deploy/osrm/prepare.sh            # writes ./osrm-data/region.osrm* and ./osrm-data/measure.txt
#
# The script prints peak memory and file sizes of every step: that is the measurement we need for the production sizing.
set -euo pipefail

IMAGE="${OSRM_IMAGE:-ghcr.io/project-osrm/osrm-backend:v5.27.1}"   # keep equal to OSRM_IMAGE in .env on the server
BASE="https://download.geofabrik.de/europe"
COUNTRIES=(lithuania latvia estonia poland czech-republic slovakia germany denmark)
WORK="$(pwd)/osrm-data"
mkdir -p "$WORK"
cd "$WORK"

command -v osmium >/dev/null || { apt-get update -qq && apt-get install -y -qq osmium-tool; }

for c in "${COUNTRIES[@]}"; do
  [ -f "$c-latest.osm.pbf" ] || curl -fL --retry 3 -o "$c-latest.osm.pbf" "$BASE/$c-latest.osm.pbf"
done
ls -lh ./*.osm.pbf | tee measure.txt

[ -f region.osm.pbf ] || osmium merge -o region.osm.pbf "${COUNTRIES[@]/%/-latest.osm.pbf}"
ls -lh region.osm.pbf | tee -a measure.txt

run() {   # $1 = step name, the rest = osrm command; prints the peak memory that OSRM itself reports for the step
  local name="$1"; shift
  docker run --rm -v "$WORK:/data" "$IMAGE" "$@" 2>&1 | tee "log-$name.txt"
  echo "$name: $(grep -h 'peak bytes used' "log-$name.txt" | tail -1 | awk '{printf "peak %.1f GB", $NF/1073741824}')" | tee -a measure.txt
}

run extract osrm-extract -p /opt/car.lua /data/region.osm.pbf
run partition osrm-partition /data/region.osrm
run customize osrm-customize /data/region.osrm

du -ch region.osrm* | tail -1 | tee -a measure.txt
echo "Done. Copy region.osrm* to the production server into ./osrm-data/ (the .osm.pbf files are not needed there)."
