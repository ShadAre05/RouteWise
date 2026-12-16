-- V012: the currency a trip was shown in and the rate of that moment. All amounts of a trip stay in euro; the pair is
-- only used to show the trip in the history as it was seen when it was calculated. Old trips are in euro (rate 1).
ALTER TABLE trips
  ADD COLUMN display_currency char(3) NOT NULL DEFAULT 'EUR' CHECK (display_currency IN ('EUR','PLN','CZK','DKK','HUF')),
  ADD COLUMN fx_rate numeric(12,6) NOT NULL DEFAULT 1 CHECK (fx_rate > 0);
COMMENT ON COLUMN trips.display_currency IS 'Currency of the display (EUR or the currency of a supported country).';
COMMENT ON COLUMN trips.fx_rate IS 'Units of display_currency for one euro (ECB reference rate) at the time of the calculation.';
