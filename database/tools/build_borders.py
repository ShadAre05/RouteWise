#!/usr/bin/env python3
"""Builds db/seed/S01_countries.sql from Natural Earth 1:10m country borders (public domain).

    curl -L -o ne_10m_admin_0_countries.geojson \
      https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_0_countries.geojson
    python3 tools/build_borders.py ne_10m_admin_0_countries.geojson > db/seed/S01_countries.sql

Needs shapely. The borders are simplified to about 50 m and islands smaller than about 20 km2 are dropped."""

import json
import sys

from shapely.geometry import MultiPolygon, shape

COUNTRIES = [  # code, name, time zone
    ("LT", "Lithuania", "Europe/Vilnius"),
    ("LV", "Latvia", "Europe/Riga"),
    ("EE", "Estonia", "Europe/Tallinn"),
    ("PL", "Poland", "Europe/Warsaw"),
    ("DE", "Germany", "Europe/Berlin"),
    ("DK", "Denmark", "Europe/Copenhagen"),
    ("CZ", "Czechia", "Europe/Prague"),
    ("SK", "Slovakia", "Europe/Bratislava"),
    ("AT", "Austria", "Europe/Vienna"),
    ("HU", "Hungary", "Europe/Budapest"),
    ("SI", "Slovenia", "Europe/Ljubljana"),
]
TOLERANCE_DEG = 0.0005  # about 50 m
MIN_ISLAND_DEG2 = 0.002  # about 20 km2


def wkt(geometry) -> str:
    polygons = [geometry] if geometry.geom_type == "Polygon" else list(geometry.geoms)
    polygons = [p for p in polygons if p.area >= MIN_ISLAND_DEG2]
    simple = MultiPolygon([p.simplify(TOLERANCE_DEG, preserve_topology=True) for p in polygons])

    def ring(r):
        return "(" + ", ".join(f"{x:.4f} {y:.4f}" for x, y in r.coords) + ")"

    parts = ["(" + ", ".join([ring(p.exterior), *(ring(i) for i in p.interiors)]) + ")" for p in simple.geoms]
    return "MULTIPOLYGON (" + ", ".join(parts) + ")"


def main(path: str) -> None:
    features = {f["properties"]["ISO_A2"]: f for f in json.load(open(path, encoding="utf-8"))["features"]}
    print("-- Reference seed 01: countries (11 supported countries, US-07/US-29).")
    print("-- Geometry: Natural Earth 1:10m (public domain), simplified to about 50 m by tools/build_borders.py.")
    print("-- Idempotent: can be re-run safely.")
    print("INSERT INTO rw.countries (code, name, timezone, geom) VALUES")
    rows = []
    for code, name, zone in COUNTRIES:
        rows.append(f"('{code}', '{name}', '{zone}',\n  ST_SetSRID(ST_GeomFromText('{wkt(shape(features[code]['geometry']))}'),4326))")
    print(",\n".join(rows))
    print("ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name, timezone = EXCLUDED.timezone, geom = EXCLUDED.geom;")


if __name__ == "__main__":
    main(sys.argv[1])
