"""Exchange rates for the display currency chosen in the app (all amounts of the API stay in euro)."""

from app.clients.ecb import EcbClient
from app.core.cache import TtlCache
from app.domain.models import CurrencyRates

FRESH_SECONDS = 6 * 3600  # the ECB publishes once a working day, around 16:00 CET
FALLBACK_SECONDS = 10 * 60  # try the ECB again soon after a failure


class CurrencyService:
    def __init__(self, client: EcbClient, cache: TtlCache | None = None, retry_cache: TtlCache | None = None) -> None:
        self._client = client
        self._ok = cache or TtlCache(FRESH_SECONDS, max_entries=1)
        self._failed = retry_cache or TtlCache(FALLBACK_SECONDS, max_entries=1)

    def latest(self) -> CurrencyRates:
        found, value = self._ok.get("rates")
        if found:
            return value
        found, value = self._failed.get("rates")
        if found:
            return value
        rates = self._client.latest()
        (self._ok if rates.source == "ecb" else self._failed).put("rates", rates)
        return rates
