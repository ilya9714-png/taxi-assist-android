package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OfferFareParserTest {
    @Test fun parsesAmountBeforeRubleSymbol() {
        assertEquals(1250.0, OfferFareParser.extractFare("Цена пассажиру 1 250 ₽"))
    }

    @Test fun parsesAmountAfterRubleWord() {
        assertEquals(2500.0, OfferFareParser.extractFare("Стоимость: руб. 2 500"))
    }

    @Test fun parsesDecimalComma() {
        assertEquals(1250.5, OfferFareParser.extractFare("1 250,50 рублей"))
    }

    @Test fun rejectsTextWithoutExplicitCurrency() {
        assertNull(OfferFareParser.extractFare("Маршрут 1250 метров"))
    }

    @Test fun rejectsAmountsOutsideSafeRange() {
        assertNull(OfferFareParser.extractFare("5 ₽"))
        assertNull(OfferFareParser.extractFare("150 001 ₽"))
    }
}
