-- Reference seed 02: speed profiles, road charges (lodging rates are in S04).
-- !! Speed profiles are DEMO VALUES. They make the application work out of the box; they are NOT
-- !! verified data. The administrator must check each row against its official source and update 'source'/'checked_on'
-- !! before production use (the 'source' column says so on every row).
-- Road charges (the last statement) are the 2026 prices of the operators, see the comments there.
-- Idempotent: the demo speed rows are skipped when present (ON CONFLICT DO NOTHING), road charges are brought up to date.

INSERT INTO speed_profiles (country_code, season, avg_speed_kmh, motorway_limit_kmh, limit_note, source, checked_on) VALUES
 ('LT','summer', 88, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('LT','winter', 80, 110, NULL,                           'DEMO seed - not verified', current_date),
 ('LV','summer', 82, 110, NULL,                           'DEMO seed - not verified', current_date),
 ('LV','winter', 76, 110, NULL,                           'DEMO seed - not verified', current_date),
 ('EE','summer', 84, 110, NULL,                           'DEMO seed - not verified', current_date),
 ('EE','winter', 76,  90, 'lower limit in winter',        'DEMO seed - not verified', current_date),
 ('PL','summer', 90, 140, NULL,                           'DEMO seed - not verified', current_date),
 ('PL','winter', 84, 140, NULL,                           'DEMO seed - not verified', current_date),
 ('DE','summer', 98, NULL,'no general limit, advised 130','DEMO seed - not verified', current_date),
 ('DE','winter', 92, NULL,'no general limit, advised 130','DEMO seed - not verified', current_date),
 ('DK','summer', 92, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('DK','winter', 86, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('CZ','summer', 90, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('CZ','winter', 84, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('SK','summer', 88, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('SK','winter', 82, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('AT','summer', 98, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('AT','winter', 90, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('HU','summer', 92, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('HU','winter', 86, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('SI','summer', 90, 130, NULL,                           'DEMO seed - not verified', current_date),
 ('SI','winter', 84, 130, NULL,                           'DEMO seed - not verified', current_date)
ON CONFLICT (country_code, season) DO NOTHING;

-- Road charges for a passenger car, prices of 2026, checked on 15 Dec 2026. Currency conversion: ECB reference rates of
-- 10 Dec 2026 (1 EUR = 4.4595 PLN, 24.474 CZK, 7.474 DKK, 367.63 HUF).
--  A vignette is charged once per country in which the route uses a motorway for at least 1 km (backend).
--  CZ  e-vignette 10 days 300 CZK = 12.26 EUR (edalnice.gov.cz price list valid from 1 Jan 2026)
--  SK  e-vignette 10 days 10.80 EUR (eznamka.sk, NDS)
--  PL  the concession motorways (A1, A2, A4) are priced as sections in toll_objects (S03); the state roads have no
--      charge for passenger cars, so the toll tag of OSM on them is not charged. The old per-km average row is deleted.
--  AT  e-vignette 10 days 12.80 EUR (ASFINAG, oesterreich.gv.at); tunnels and section tolls are in toll_objects
--  HU  e-vignette D1 10 days 6,990 HUF = 19.01 EUR: the price valid from 1 Jan 2027 (until 31 Dec 2026 it is 6,900 HUF = 18.77 EUR),
--      nemzetiutdij.hu, ECB rate 367.63 HUF of 10 Dec 2026
--  SI  e-vignette 2A 7 days 16.00 EUR (DARS); Slovenia has no 10-day vignette
--  DK  the Great Belt bridge costs a fixed amount per crossing, which this table cannot express: it is in toll_objects
--      (S03). There is no DK row here.
--  LT, LV, EE, DE  no charge for a passenger car on the roads of the route (DE: only a few local tunnels): a row with
--      the rate 0 makes the app say "No charge for passenger cars" instead of "no data".
DELETE FROM toll_tariffs WHERE name IN ('Motorway vignette, 10 days (demo)', 'Paid motorway section (demo)');

INSERT INTO toll_tariffs (country_code, kind, name, rate_eur, unit, checked_on) VALUES
 ('CZ','vignette','Motorway vignette, 10 days',                 12.260, 'per_trip', '2026-12-15'),
 ('SK','vignette','Motorway vignette, 10 days',                 10.800, 'per_trip', '2026-12-15'),
 ('AT','vignette','Motorway vignette, 10 days',                 12.800, 'per_trip', '2026-12-16'),
 ('HU','vignette','Motorway vignette D1, 10 days',              19.010, 'per_trip', '2026-12-16'),
 ('SI','vignette','Motorway vignette 2A, 7 days',               16.000, 'per_trip', '2026-12-16'),
 ('PL','toll',    'No per-km charge; concession sections in toll_objects', 0.000, 'per_trip', '2026-12-16'),
 ('LT','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15'),
 ('LV','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15'),
 ('EE','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15'),
 ('DE','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15')
ON CONFLICT (country_code, kind, name) DO UPDATE SET rate_eur = EXCLUDED.rate_eur, unit = EXCLUDED.unit, checked_on = EXCLUDED.checked_on;

-- The earlier per-km average for Poland is replaced by section prices in toll_objects.
DELETE FROM toll_tariffs WHERE country_code = 'PL' AND kind = 'toll' AND unit = 'per_km';
