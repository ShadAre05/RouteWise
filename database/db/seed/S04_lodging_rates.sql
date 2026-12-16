-- Reference seed 04: typical price of one night per country and class (EUR), the "standard" class is the base.
-- Idempotent: the prices are brought up to date on every run (like the road charges in S02).
--
-- The estimate of a night is one flat price of 60 EUR in every country (the decision of the project owner, 16 Dec 2026).
-- It is a planning figure, not a market statistic. The earlier country prices (69-173 EUR) came from two sources that
-- measure different things (AirDNA rates of holiday rentals, EU reimbursement rates of business trips) and could not
-- be compared; the user can always enter the real price of the night in the app (US-24).
-- The app offers no class any more and always asks for "standard"; the classes stay in the table and in the API for
-- clients that send `lodging_class` (the factors economy 0.7 and comfort 1.8 are an assumption of the project).
INSERT INTO lodging_rates (country_code, class, nightly_eur, checked_on)
SELECT c.code, l.class, round(b.base * l.factor, 2), date '2026-12-16'
  FROM (VALUES ('LT',60),('LV',60),('EE',60),('PL',60),('HU',60),
               ('DE',60),('DK',60),('CZ',60),('SK',60),('AT',60),('SI',60)) AS b(code, base)
  JOIN countries c ON c.code = b.code
 CROSS JOIN (VALUES ('economy'::lodging_class, 0.7), ('standard', 1.0), ('comfort', 1.8)) AS l(class, factor)
ON CONFLICT (country_code, class) DO UPDATE SET nightly_eur = EXCLUDED.nightly_eur, checked_on = EXCLUDED.checked_on;
