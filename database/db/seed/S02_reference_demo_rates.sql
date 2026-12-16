-- Reference seed 02: speed profiles, lodging rates, road charges.
-- !! Speed profiles and lodging rates are DEMO VALUES. They make the application work out of the box; they are NOT
-- !! verified data. The administrator must check each row against its official source and update 'source'/'checked_on'
-- !! before production use (the 'source' column says so on every row).
-- Road charges (the last statement) are the 2026 prices of the operators, see the comments there.
-- Idempotent: the demo rows are skipped when present (ON CONFLICT DO NOTHING), road charges are brought up to date.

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

INSERT INTO lodging_rates (country_code, class, nightly_eur, checked_on)
SELECT c.code, l.class, round(b.base * l.factor, 2), current_date
  FROM (VALUES ('LT',55),('LV',58),('EE',65),('PL',52),('DE',90),('DK',110),('CZ',60),('SK',55),('AT',85),('HU',55),('SI',70)) AS b(code, base)
  JOIN countries c ON c.code = b.code
 CROSS JOIN (VALUES ('economy'::lodging_class, 0.7), ('standard', 1.0), ('comfort', 1.8)) AS l(class, factor)
ON CONFLICT (country_code, class) DO NOTHING;            -- DEMO values, verify before production

-- Road charges for a passenger car, prices of 2026, checked on 15 Dec 2026. Currency conversion: ECB reference rates of
-- 10 Dec 2026 (1 EUR = 4.4595 PLN, 24.474 CZK, 7.474 DKK, 367.63 HUF).
--  A vignette is charged once per country in which the route uses a motorway for at least 1 km (backend).
--  CZ  e-vignette 10 days 300 CZK = 12.26 EUR (edalnice.gov.cz price list valid from 1 Jan 2026)
--  SK  e-vignette 10 days 10.80 EUR (eznamka.sk, NDS)
--  PL  per-kilometre average of the three concession motorways: A1 Rusocin-Nowa Wies 29.90 PLN / 152 km,
--      A2 Swiecko-Konin 138 PLN / 255 km, A4 Katowice-Krakow 36 PLN / 61 km = 203.90 PLN / 468 km = 0.436 PLN/km
--      = 0.098 EUR/km. It is an average: the real price is a fixed amount per section. A4 becomes free on 16 Mar 2027.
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
 ('PL','toll',    'Concession motorways A1/A2/A4, average',      0.098, 'per_km',   '2026-12-15'),
 ('LT','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15'),
 ('LV','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15'),
 ('EE','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15'),
 ('DE','toll',    'No charge for passenger cars',                0.000, 'per_trip', '2026-12-15')
ON CONFLICT (country_code, kind, name) DO UPDATE SET rate_eur = EXCLUDED.rate_eur, unit = EXCLUDED.unit, checked_on = EXCLUDED.checked_on;
