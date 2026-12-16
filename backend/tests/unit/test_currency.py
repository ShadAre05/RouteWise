from datetime import date
from decimal import Decimal

import httpx
import pytest

from app.clients import ecb
from app.core.cache import TtlCache
from app.domain.models import CurrencyRates
from app.services.currency_service import CurrencyService

XML = """<?xml version="1.0" encoding="UTF-8"?>
<gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01" xmlns="http://www.ecb.int/vocabulary/2002-08-01/eurofxref">
<Cube><Cube time="2026-12-15">
<Cube currency="USD" rate="1.0500"/><Cube currency="CZK" rate="24.300"/><Cube currency="DKK" rate="7.4600"/>
<Cube currency="HUF" rate="370.10"/><Cube currency="PLN" rate="4.3000"/>
</Cube></Cube></gesmes:Envelope>"""


def test_parse_rates_keeps_the_four_currencies_and_the_day():
    rates = ecb.parse_rates(XML)
    assert rates.day == date(2026, 12, 15) and rates.source == "ecb"
    assert rates.rates == {
        "PLN": Decimal("4.3000"),
        "CZK": Decimal("24.300"),
        "DKK": Decimal("7.4600"),
        "HUF": Decimal("370.10"),
    }


@pytest.mark.parametrize(
    "text", ["<a>", XML.replace('<Cube currency="PLN" rate="4.3000"/>', ""), XML.replace("4.3000", "0")]
)
def test_parse_rates_rejects_a_broken_file(text):
    with pytest.raises(ValueError):
        ecb.parse_rates(text)


def test_client_uses_the_fallback_when_the_ecb_fails():
    down = httpx.Client(transport=httpx.MockTransport(lambda request: httpx.Response(503)))
    assert ecb.EcbClient("test", http=down).latest() is ecb.FALLBACK
    ok = httpx.Client(transport=httpx.MockTransport(lambda request: httpx.Response(200, text=XML)))
    assert ecb.EcbClient("test", http=ok).latest().rates["PLN"] == Decimal("4.3000")


def test_service_caches_good_rates_and_retries_a_failure_later():
    calls = []

    class Client:
        def latest(self):
            calls.append(1)
            return CurrencyRates(date(2026, 12, 15), {"PLN": Decimal("4.3")}, "ecb" if len(calls) > 1 else "fallback")

    service = CurrencyService(
        Client(), TtlCache(100, 1, clock=lambda: 0), TtlCache(10, 1, clock=iter([0, 0, 20, 20]).__next__)
    )
    assert service.latest().source == "fallback" and service.latest().source == "fallback"  # failure kept for a while
    assert len(calls) == 1
    assert service.latest().source == "ecb" and service.latest().source == "ecb"  # retried after the pause, then cached
    assert len(calls) == 2
