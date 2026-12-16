"""Daily euro reference rates of the European Central Bank (https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml).

The XML has one `<Cube currency="PLN" rate="4.4595"/>` per currency inside `<Cube time="2026-12-10">`. A rate says how
many units of the currency one euro buys. The reference rates are informative, not the rates of a bank or a card.
"""

import logging
import xml.etree.ElementTree as ET  # the file comes from the ECB over HTTPS and is not user input
from datetime import date
from decimal import Decimal, InvalidOperation

import httpx

from app.domain.models import CurrencyRates

log = logging.getLogger(__name__)

URL = "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml"
CURRENCIES = ("PLN", "CZK", "DKK", "HUF")  # the non-euro currencies of the supported countries
# ECB reference rates of 10 Dec 2026: used when the ECB cannot be reached
FALLBACK = CurrencyRates(
    date(2026, 12, 10),
    {"PLN": Decimal("4.4595"), "CZK": Decimal("24.474"), "DKK": Decimal("7.474"), "HUF": Decimal("367.63")},
    "fallback",
)


def parse_rates(xml_text: str) -> CurrencyRates:
    """Rates of the supported currencies; ValueError when the file is not the ECB format or a rate is missing."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        raise ValueError("not an XML file") from exc
    rates: dict[str, Decimal] = {}
    day: date | None = None
    for node in root.iter():
        if not node.tag.endswith("Cube"):
            continue
        if "time" in node.attrib:
            day = date.fromisoformat(node.attrib["time"])
        code = node.attrib.get("currency")
        if code in CURRENCIES:
            try:
                rate = Decimal(node.attrib["rate"])
            except (KeyError, InvalidOperation) as exc:
                raise ValueError(f"bad rate of {code}") from exc
            if rate <= 0:
                raise ValueError(f"bad rate of {code}")
            rates[code] = rate
    if day is None or set(rates) != set(CURRENCIES):
        raise ValueError("the file has no date or misses a currency")
    return CurrencyRates(day, rates, "ecb")


class EcbClient:
    def __init__(self, user_agent: str, timeout: float = 10.0, http: httpx.Client | None = None) -> None:
        self._http = http or httpx.Client(timeout=timeout)
        self._headers = {"User-Agent": user_agent}

    def latest(self) -> CurrencyRates:
        """The newest rates; the fixed fallback rates when the ECB does not answer or the file is not understood."""
        try:
            response = self._http.get(URL, headers=self._headers)
            response.raise_for_status()
            return parse_rates(response.text)
        except (httpx.HTTPError, ValueError) as exc:
            log.warning("ECB rates not available, the fallback rates are used: %s", exc)
            return FALLBACK
