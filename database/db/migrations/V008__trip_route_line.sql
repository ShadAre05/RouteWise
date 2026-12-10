-- V008: the coarse route of a saved trip (history map).
-- Privacy: exact coordinates are still never stored. The line is rounded to 2 decimals (about 1 km), its first and
-- last 2 km are cut off (so the start and the destination cannot be read from it), and a night stop keeps the
-- name of the town plus the same rounded point. Rows are only inserted and deleted with the trip (history is immutable).

CREATE TABLE trip_route_points (
  trip_id uuid         NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
  seq     smallint     NOT NULL CHECK (seq >= 0),
  lon     numeric(5,2) NOT NULL CHECK (lon BETWEEN -180 AND 180),
  lat     numeric(4,2) NOT NULL CHECK (lat BETWEEN -90 AND 90),
  PRIMARY KEY (trip_id, seq)
);
COMMENT ON TABLE trip_route_points IS 'Coarse route line of a trip: points rounded to ~1 km, ends cut by 2 km.';

CREATE TABLE trip_night_stops (
  trip_id       uuid         NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
  night         smallint     NOT NULL CHECK (night > 0),
  km_from_start numeric(7,1) NOT NULL CHECK (km_from_start >= 0),
  country_code  char(2)      NOT NULL REFERENCES countries(code),
  city          varchar(80),
  lon           numeric(5,2) NOT NULL CHECK (lon BETWEEN -180 AND 180),
  lat           numeric(4,2) NOT NULL CHECK (lat BETWEEN -90 AND 90),
  PRIMARY KEY (trip_id, night)
);
COMMENT ON TABLE trip_night_stops IS 'Overnight stops of a trip: town name and a point rounded to ~1 km.';

ALTER TABLE trip_route_points ENABLE ROW LEVEL SECURITY;
ALTER TABLE trip_night_stops  ENABLE ROW LEVEL SECURITY;
CREATE POLICY route_points_self ON trip_route_points FOR ALL TO app_write
  USING      (EXISTS (SELECT 1 FROM trips t WHERE t.id = trip_id AND t.user_id = current_app_user()))
  WITH CHECK (EXISTS (SELECT 1 FROM trips t WHERE t.id = trip_id AND t.user_id = current_app_user()));
CREATE POLICY night_stops_self ON trip_night_stops FOR ALL TO app_write
  USING      (EXISTS (SELECT 1 FROM trips t WHERE t.id = trip_id AND t.user_id = current_app_user()))
  WITH CHECK (EXISTS (SELECT 1 FROM trips t WHERE t.id = trip_id AND t.user_id = current_app_user()));
GRANT SELECT, INSERT, DELETE ON trip_route_points, trip_night_stops TO app_write;
