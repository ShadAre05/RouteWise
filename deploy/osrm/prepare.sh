#!/usr/bin/env bash
# Prepares the map data for our own OSRM (needed for "no tolls": the public demo server does not support exclude=toll).
# Run on a TEMPORARY server with >= 64 GB RAM, or with 32 GB RAM and a 64 GB swap file, and >= 60 GB disk (Ubuntu + Docker),
# not on the production server. Measured for the eleven countries: osrm-extract peaks at 30.0 GB (it failed with
# std::bad_alloc on 30 GiB without swap), osrm-partition at 15.6 GB, osrm-customize at 11.6 GB; the result is 17 GB.
#   fallocate -l 64G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
# Delete the temporary server afterwards.
#
#   bash deploy/osrm/prepare.sh            # writes ./osrm-data/region.osrm* and ./osrm-data/measure.txt
#
# Result: map data of eleven countries (LT LV EE PL CZ SK DE DK AT HU SI) and a profile that knows exclude=toll,ferry.
# After copying it to the server set OSRM_NO_TOLLS_EXCLUDE=toll,ferry in .env.
# The script prints peak memory and file sizes of every step: that is the measurement we need for the production sizing.
set -euo pipefail

IMAGE="${OSRM_IMAGE:-ghcr.io/project-osrm/osrm-backend:v5.27.1}"   # keep equal to OSRM_IMAGE in .env on the server
BASE="https://download.geofabrik.de/europe"
COUNTRIES=(lithuania latvia estonia poland czech-republic slovakia germany denmark austria hungary slovenia)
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
  docker run --rm -v "$WORK:/data" -v "$WORK/car.lua:/opt/car.lua:ro" "$IMAGE" "$@" 2>&1 | tee "log-$name.txt"
  echo "$name: $(grep -h 'peak bytes used' "log-$name.txt" | tail -1 | awk '{printf "peak %.1f GB", $NF/1073741824}')" | tee -a measure.txt
}

# The standard car profile can exclude only one road class at a time (toll, motorway or ferry). "No tolls" must also
# avoid ferries, so a copy of the profile gets the combination toll+ferry as well (the query: exclude=toll,ferry).
docker run --rm --entrypoint cat "$IMAGE" /opt/car.lua > car.lua
grep -q "Set {'ferry'}" car.lua || { echo "car.lua of this OSRM version has no excludable ferry class: check the profile"; exit 1; }
grep -q "Set {'toll', 'ferry'}" car.lua || sed -i "0,/Set {'ferry'}/s//Set {'ferry'}, Set {'toll', 'ferry'}/" car.lua
grep -n "excludable" -A1 car.lua | tee -a measure.txt

run extract osrm-extract -p /opt/car.lua /data/region.osm.pbf   # /opt/car.lua is the changed copy (mounted over the original)
run partition osrm-partition /data/region.osrm
run customize osrm-customize /data/region.osrm

du -ch region.osrm* | tail -1 | tee -a measure.txt
echo "Done. Copy region.osrm* to the production server into ./osrm-data/ (the .osm.pbf files are not needed there)."
