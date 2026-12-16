-- V011: bridges, tunnels and road sections with a fixed price per passage (Great Belt Bridge, Austrian section tolls).
-- Per-kilometre tariffs and vignettes (toll_tariffs) cannot express them. A route is charged when its line passes within
-- radius_m of the gate point of the object (PostGIS, no dependence on how OpenStreetMap tags the road).
CREATE TABLE toll_objects (
  id           integer      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  country_code char(2)      NOT NULL REFERENCES countries(code),
  name         varchar(80)  NOT NULL,
  price_eur    numeric(7,2) NOT NULL CHECK (price_eur >= 0),
  geom         geometry(Point, 4326) NOT NULL,
  radius_m     integer      NOT NULL DEFAULT 2500 CHECK (radius_m BETWEEN 200 AND 10000),
  checked_on   date         NOT NULL,
  updated_by   uuid         REFERENCES users(id) ON DELETE SET NULL,
  updated_at   timestamptz  NOT NULL DEFAULT now(),
  CONSTRAINT toll_objects_uq UNIQUE (country_code, name)
);
CREATE INDEX toll_objects_geom_gix ON toll_objects USING gist (geom);
COMMENT ON TABLE toll_objects IS 'Fixed-price toll objects (bridges, tunnels, section tolls): charged when the route line passes the gate point.';
COMMENT ON COLUMN toll_objects.geom IS 'Gate point of the object (toll station or a portal).';
COMMENT ON COLUMN toll_objects.radius_m IS 'The route is charged when its line passes within this distance of the gate point.';

CREATE TRIGGER toll_objects_updated BEFORE UPDATE ON toll_objects FOR EACH ROW EXECUTE FUNCTION trg_set_updated_at();

GRANT SELECT ON toll_objects TO app_read;
GRANT INSERT, UPDATE, DELETE ON toll_objects TO rw_admin;
