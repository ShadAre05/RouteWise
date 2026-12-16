-- Reference seed 04: typical price of one night per country and class (EUR), the "standard" class is the base.
-- Idempotent: the prices are brought up to date on every run (like the road charges in S02).
--
-- Sources of the "standard" price, checked on 16 Dec 2026 (two sources, because no single source covers all countries):
--  LV 69, LT 70, EE 79, HU 84, PL 87   AirDNA, average daily rate of holiday rentals, trailing twelve months
--                                       (airdna.co/blog/cheapest-countries-in-europe-2026): 69.24, 69.87, 79.20, 84.07, 86.76
--  DE 128, DK 173, CZ 124, SK 100,     EU unit costs for accommodation per night, 2026 (ECAS, Information about the Unit
--  AT 132, SI 117                       Costs for travel, accommodation and subsistence 2026). These are the rates the EU
--                                       pays for a night on a business trip, not market averages.
-- The two sources measure different things (a rented flat against a reimbursed hotel night), so countries of the two
-- groups are not strictly comparable. The user can always enter the real price of the night in the app (US-24).
-- The factors of the classes (economy 0.7, comfort 1.8) are an assumption of the project, not data of the sources.
INSERT INTO lodging_rates (country_code, class, nightly_eur, checked_on)
SELECT c.code, l.class, round(b.base * l.factor, 2), date '2026-12-16'
  FROM (VALUES ('LT',70),('LV',69),('EE',79),('PL',87),('HU',84),
               ('DE',128),('DK',173),('CZ',124),('SK',100),('AT',132),('SI',117)) AS b(code, base)
  JOIN countries c ON c.code = b.code
 CROSS JOIN (VALUES ('economy'::lodging_class, 0.7), ('standard', 1.0), ('comfort', 1.8)) AS l(class, factor)
ON CONFLICT (country_code, class) DO UPDATE SET nightly_eur = EXCLUDED.nightly_eur, checked_on = EXCLUDED.checked_on;
