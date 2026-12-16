package com.routewise.app.domain

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {
    @After fun backToEuro() = Money.select("EUR")

    @Test fun euroLooksAsBefore() {
        assertEquals("€166.44", Formatting.eur("166.44"))
        assertEquals("1.400 €/l", Formatting.perLiter("1.400"))
    }

    @Test fun amountsAreShownInTheChosenCurrency() {
        Money.select("PLN")
        assertEquals("99.98 zł", Formatting.eur("22.42"))
        assertEquals("+4.46", Formatting.signedAmount(BigDecimal("1.00")))
        assertEquals("6.24 zł/l", Formatting.perLiter("1.400"))
    }

    @Test fun forintsHaveNoFractions() {
        Money.select("HUF")
        assertEquals("1,838 Ft", Formatting.eur("5.00"))
        assertEquals("515 Ft/l", Formatting.perLiter("1.400"))
    }

    @Test fun priceTypedInTheChosenCurrencyGoesToTheServerInEuro() {
        Money.select("PLN")
        assertEquals(BigDecimal("22.42"), Money.toEur(BigDecimal("99.98")))
        Money.select("HUF")
        assertEquals(BigDecimal("27.20"), Money.toEur(BigDecimal("10000")))
    }

    @Test fun unknownCurrencyFallsBackToEuroAndBadRatesAreIgnored() {
        Money.select("USD")
        assertEquals("EUR", Money.code)
        Money.update(listOf(Money.build("PLN", "4.30", 2)))
        assertTrue(Money.currencies.any { it.code == "CZK" })
        Money.update(Money.FALLBACK.map { if (it.code == "PLN") Money.build("PLN", "0", 2) else it })
        assertEquals(BigDecimal("4.4595"), Money.currencies.first { it.code == "PLN" }.perEur)
    }

    @Test fun bookingLinkAsksForTheChosenCurrency() {
        val stop = OvernightStop(Place("Warsaw", "PL", 21.0, 52.2), 640, 480, LocalDate.of(2026, 11, 11), LocalDate.of(2026, 11, 12))
        Money.select("PLN")
        assertTrue(Stops.bookingUrl(stop, 2).endsWith("&group_adults=2&no_rooms=1&selected_currency=PLN"))
        assertTrue(!Stops.bookingUrl(stop, 2, "EUR").contains("selected_currency"))
    }
}
