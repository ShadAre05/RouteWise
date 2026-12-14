-- V010: the country of the start point of a trip. It is needed to show the departure in the local time of the start
-- (the exact start coordinates are never stored). Trips saved before V010 have NULL.
ALTER TABLE trips ADD COLUMN origin_country char(2) REFERENCES countries(code);
COMMENT ON COLUMN trips.origin_country IS 'Country of the start point; the departure is shown in its local time.';
