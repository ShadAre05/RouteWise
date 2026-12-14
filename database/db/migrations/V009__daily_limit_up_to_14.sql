-- V009: the daily driving limit may be 4-14 hours (it was 4-10): drivers differ.
ALTER TABLE trips DROP CONSTRAINT trips_daily_limit_h_check;
ALTER TABLE trips ADD CONSTRAINT trips_daily_limit_h_check CHECK (daily_limit_h BETWEEN 4 AND 14);
