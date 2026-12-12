package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test fun parsesShortPickupOfferWithAddressesAndMultiplier() {
        val parsed = OfferDetailsParser.parse(
            "400 м · 2 мин\nБлижняя подача\n(А) Пятницкое шоссе, 11, подъезд 1\n" +
                "(Б) район Коммунарка, Калужское шоссе, 22-й километр, 10\n" +
                "@ Пассажир №490\nПринять ×1.90"
        )
        assertEquals(0.4, parsed.pickupKm ?: -1.0, 0.001)
        assertEquals(2, parsed.pickupMinutes)
        assertEquals("Пятницкое шоссе, 11, подъезд 1", parsed.pickupAddress)
        assertTrue(parsed.destinationAddress?.contains("Коммунарка") == true)
        assertEquals(1.9, parsed.surgeMultiplier ?: 0.0, 0.001)
        assertNull(parsed.tripKm)
        assertNull(parsed.explicitFareRub)
    }

    @Test fun parsesMediumPickupAndDoesNotTreatItAsTripDistance() {
        val parsed = OfferDetailsParser.parse(
            "2,8 км · 9 мин\nСредняя подача\n(А) Дубравная улица, 40к2, подъезд 3\n" +
                "(Б) КП Лайково, Лесная улица, 40с1\nПринять ×1.91"
        )
        assertEquals(2.8, parsed.pickupKm ?: -1.0, 0.001)
        assertEquals(9, parsed.pickupMinutes)
        assertEquals(1.91, parsed.surgeMultiplier ?: 0.0, 0.001)
        assertTrue(parsed.pickupAddress?.contains("Дубравная") == true)
        assertTrue(parsed.destinationAddress?.contains("Лайково") == true)
        assertNull(parsed.tripKm)
    }

    @Test fun parsesExplicitFareCommissionAndLabelledTrip() {
        val parsed = OfferDetailsParser.parse(
            "Комфорт Плюс\nПоездка: 8.5 км · 12 мин\nЦена заказа: 950 рублей\nКомиссия Яндекса: 23%"
        )
        assertEquals(TaxiTariff.COMFORT_PLUS, parsed.tariff)
        assertEquals(8.5, parsed.tripKm ?: 0.0, 0.001)
        assertEquals(12, parsed.tripMinutes)
        assertEquals(950.0, parsed.explicitFareRub ?: 0.0, 0.001)
        assertEquals(23.0, parsed.yandexCommissionPercent ?: 0.0, 0.001)
    }

    @Test fun recoversBothAddressesWhenOcrDropsBMarker() {
        val parsed = OfferDetailsParser.parse(
            "2,8 км · 9 мин Средняя подача Дубравная улица, 40к2, подъезд 3 " +
                "КП Лайково, Лесная улица, 40с1 @ Пассажир Принять x1.91"
        )
        assertTrue(parsed.pickupAddress?.contains("Дубравная") == true)
        assertTrue(parsed.destinationAddress?.contains("Лайково") == true)
        assertTrue(parsed.destinationAddress?.contains("Лесная") == true)
    }

    @Test fun recoversAddressPairWhenOcrLosesDestinationMarker() {
        val parsed = OfferDetailsParser.parse(
            "400 м - 2 мин Ближняя подача | (А) Пятницкое шоссе, 11, подъезд 1 " +
                "район Коммунарка, Калужское шоссе, 22-й километр, 10 @ Пассажир"
        )
        assertTrue(parsed.pickupAddress?.contains("Пятницкое") == true)
        assertTrue(parsed.destinationAddress?.contains("Коммунарка") == true)
        assertTrue(parsed.destinationAddress?.contains("Калужское") == true)
    }
}
