-- Reference seed 03: toll objects with a fixed price per passage, passenger car, prices of 2026 (checked on 16 Dec 2026).
-- The route is charged when its line passes within radius_m of the gate point. Idempotent; prices are brought up to date.
-- Prices: Austria asfinag.at / oesterreich.gv.at and ADAC; Great Belt storebaelt.dk (card and cash 235 DKK; 205 DKK with
-- bizz or number plate payment is not assumed), converted with the ECB reference rate of 10 Dec 2026 (1 EUR = 7.474 DKK).
-- Gate points (Brenner: the toll plaza of Schoenberg is only approximate, the 3 km radius covers the error): the portals of the tunnels (Wikipedia, structurae.net), Sprogo island in the middle of the Great Belt, the
-- toll station Schoenberg of the Brenner motorway (approximate position, 3 km radius).
-- Gleinalm: the north portal (Wikipedia, 47.2944 N 15.0779 E), 1.5 km radius. Not in the list: Oresund and Brenner to Italy
-- (Sweden and Italy are not supported); Warnow and Herren tunnels in Germany (prices not verified).
INSERT INTO rw.toll_objects (country_code, name, price_eur, geom, radius_m, checked_on) VALUES
 ('DK', 'Great Belt Bridge',                     31.44, ST_SetSRID(ST_MakePoint(10.975, 55.333), 4326), 4000, '2026-12-16'),
 ('AT', 'A10 Tauern and Katschberg tunnels',     15.00, ST_SetSRID(ST_MakePoint(13.428, 47.203), 4326), 2500, '2026-12-16'),
 ('AT', 'S16 Arlberg tunnel',                    13.00, ST_SetSRID(ST_MakePoint(10.313, 47.141), 4326), 2500, '2026-12-16'),
 ('AT', 'A11 Karawanken tunnel',                  9.00, ST_SetSRID(ST_MakePoint(14.023, 46.520), 4326), 2500, '2026-12-16'),
 ('AT', 'A9 Gleinalm tunnel',                    12.00, ST_SetSRID(ST_MakePoint(15.078, 47.294), 4326), 1500, '2026-12-16'),
 ('AT', 'A9 Bosruck tunnel',                      7.00, ST_SetSRID(ST_MakePoint(14.331, 47.637), 4326), 2500, '2026-12-16'),
 ('AT', 'A13 Brenner motorway',                  12.50, ST_SetSRID(ST_MakePoint(11.395, 47.185), 4326), 3000, '2026-12-16')
ON CONFLICT (country_code, name) DO UPDATE
  SET price_eur = EXCLUDED.price_eur, geom = EXCLUDED.geom, radius_m = EXCLUDED.radius_m, checked_on = EXCLUDED.checked_on;
