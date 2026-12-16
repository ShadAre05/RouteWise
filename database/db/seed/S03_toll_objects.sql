-- Reference seed 03: toll objects with a fixed price per passage, passenger car, prices of 2026 (checked on 16 Dec 2026).
-- The route is charged when its line passes within radius_m of the gate point. Idempotent; prices are brought up to date.
-- Prices: Austria asfinag.at / oesterreich.gv.at and ADAC; Great Belt storebaelt.dk (card and cash 235 DKK; 205 DKK with
-- bizz or number plate payment is not assumed), converted with the ECB reference rate of 10 Dec 2026 (1 EUR = 7.474 DKK).
-- Ferries (names start with 'Ferry '): the price of one passenger car with its driver one way on the Scandlines
-- crossings. The real price is dynamic (season, day, time, ticket type, booking time): about 60-180 EUR on
-- Puttgarden-Rodby and 75-240 EUR on Rostock-Gedser. The value is a typical standard price taken from the offers of the
-- operator and of ferry-booking sites in 2026 (scandlines.com/prices, aferry.com, pincamp.de), not an exact tariff.
-- Gate points (Brenner: the toll plaza of Schoenberg is only approximate, the 3 km radius covers the error): the portals of the tunnels (Wikipedia, structurae.net), Sprogo island in the middle of the Great Belt, the
-- toll station Schoenberg of the Brenner motorway (approximate position, 3 km radius).
-- Poland: the three concession motorways, priced as sections for a passenger car (2026 tariffs of the operators, PLN
-- converted with the ECB rate of 10 Dec 2026, 1 EUR = 4.4595 PLN). A1 Gdansk-Torun 29.90 PLN is one price for the
-- whole section, the gate point is the toll station Nowe Marzy (GDDKiA table of junctions, 53.4654 N 18.6200 E).
-- A2 Swiecko-Konin (141 PLN in total, autostrada-a2.pl) is split in three parts by the price lists: Swiecko-Nowy Tomysl
-- 18 PLN, Nowy Tomysl-Poznan West about 34 PLN, the rest Poznan-Konin 89 PLN; the gate points are only approximate
-- (near Torzym, Buk and Slupca). A4 Katowice-Krakow: 18 PLN at each of the two plazas (Mysłowice km 351.7, Balice km 400.4;
-- stalexport, from 1 Apr 2026); the plaza coordinates are approximate. A4 becomes free on 16 Mar 2027.
-- Partial trips (for example Poznan-Konin only) are charged in full for every gate the line passes, the radius is 3-4 km.
-- Gleinalm: the north portal (Wikipedia, 47.2944 N 15.0779 E), 1.5 km radius. Not in the list: Oresund and Brenner to Italy
-- (Sweden and Italy are not supported); Warnow and Herren tunnels in Germany (prices not verified).
INSERT INTO rw.toll_objects (country_code, name, price_eur, geom, radius_m, checked_on) VALUES
 ('DK', 'Great Belt Bridge',                     31.44, ST_SetSRID(ST_MakePoint(10.975, 55.333), 4326), 4000, '2026-12-16'),
 ('AT', 'A10 Tauern and Katschberg tunnels',     15.00, ST_SetSRID(ST_MakePoint(13.428, 47.203), 4326), 2500, '2026-12-16'),
 ('AT', 'S16 Arlberg tunnel',                    13.00, ST_SetSRID(ST_MakePoint(10.313, 47.141), 4326), 2500, '2026-12-16'),
 ('AT', 'A11 Karawanken tunnel',                  9.00, ST_SetSRID(ST_MakePoint(14.023, 46.520), 4326), 2500, '2026-12-16'),
 ('DK', 'Ferry Puttgarden-Rodby',               80.00, ST_SetSRID(ST_MakePoint(11.289, 54.576), 4326), 4000, '2026-12-16'),
 ('DK', 'Ferry Rostock-Gedser',                 114.00, ST_SetSRID(ST_MakePoint(12.020, 54.360), 4326), 8000, '2026-12-16'),
 ('AT', 'A9 Gleinalm tunnel',                    12.00, ST_SetSRID(ST_MakePoint(15.078, 47.294), 4326), 1500, '2026-12-16'),
 ('AT', 'A9 Bosruck tunnel',                      7.00, ST_SetSRID(ST_MakePoint(14.331, 47.637), 4326), 2500, '2026-12-16'),
 ('AT', 'A13 Brenner motorway',                  12.50, ST_SetSRID(ST_MakePoint(11.395, 47.185), 4326), 3000, '2026-12-16'),
 ('PL', 'A1 Gdansk-Torun',                        6.70, ST_SetSRID(ST_MakePoint(18.620, 53.465), 4326), 3000, '2026-12-16'),
 ('PL', 'A2 Swiecko-Nowy Tomysl',                 4.04, ST_SetSRID(ST_MakePoint(15.070, 52.295), 4326), 4000, '2026-12-16'),
 ('PL', 'A2 Nowy Tomysl-Poznan',                  7.62, ST_SetSRID(ST_MakePoint(16.510, 52.350), 4326), 4000, '2026-12-16'),
 ('PL', 'A2 Poznan-Konin',                       19.96, ST_SetSRID(ST_MakePoint(17.870, 52.270), 4326), 4000, '2026-12-16'),
 ('PL', 'A4 Myslowice plaza',                     4.04, ST_SetSRID(ST_MakePoint(19.160, 50.215), 4326), 4000, '2026-12-16'),
 ('PL', 'A4 Balice plaza',                        4.04, ST_SetSRID(ST_MakePoint(19.810, 50.070), 4326), 4000, '2026-12-16')
ON CONFLICT (country_code, name) DO UPDATE
  SET price_eur = EXCLUDED.price_eur, geom = EXCLUDED.geom, radius_m = EXCLUDED.radius_m, checked_on = EXCLUDED.checked_on;
