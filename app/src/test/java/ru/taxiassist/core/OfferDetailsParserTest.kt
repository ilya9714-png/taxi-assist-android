package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfferDetailsParserTest {
    @Test
    fun parsesRussianYandexOfferCardWithCyrillicAddresses() {
        val text = """
            Ближняя подача
            2,1 км · 5 мин
            A
            Дмитровское шоссе, 51к1
            Б
            Дмитровское шоссе, 88к2
            Пассажир
            ★ 5.00
            Принять
        """.trimIndent()

        val offer = OfferDetailsParser.parse(text)

        assertEquals(2.1, offer.pickupKm)
        assertEquals(5, offer.pickupMinutes)
        assertTrue(offer.pickupAddress.orEmpty().contains("Дмитровское шоссе"))
        assertTrue(offer.destinationAddress.orEmpty().contains("88к2"))
        assertEquals(null, offer.surgeMultiplier)
    }
    @Test
    fun parsesUploadedScreenshotOfferEvenWhenOcrTurnsBulletIntoColon() {
        val text = """
            TAXI ASSIST OCR РАБОТАЕТ
            Подача и время не распознаны
            1,6 км: 5 мин
            Комиссия снижена
            Ближняя подача Комфорт
            (А) Алтуфьевское шоссе, 12
            (Б) проезд Кирова, 12
            Пассажир
            5.00
            Принять x2.80
        """.trimIndent()

        val offer = OfferDetailsParser.parse(text)

        assertEquals(1.6, offer.pickupKm)
        assertEquals(5, offer.pickupMinutes)
        assertEquals(TaxiTariff.COMFORT, offer.tariff)
        assertEquals(2.8, offer.surgeMultiplier)
        assertTrue(offer.pickupAddress.orEmpty().contains("Алтуфьевское шоссе, 12"))
        assertTrue(offer.destinationAddress.orEmpty().contains("проезд Кирова, 12"))
        assertEquals(null, offer.explicitFareRub)
    }

    @Test
    fun rejectsAcceptedRideNavigationScreenAsIncomingOffer() {
        val text = """
            TAXI ASSIST
            10 KM
            Потом
            11 км
            16 мин
            Долгопрудный, Старое Дмитровское шоссе, 11, подъезд 5
            Оплата картой
            Комфорт+
        """.trimIndent()

        assertEquals(false, OfferDetailsParser.isIncomingOffer(text))
        val parsed = OfferDetailsParser.parse(text)
        assertEquals(null, parsed.pickupKm)
        assertEquals(null, parsed.pickupMinutes)
    }

    @Test
    fun acceptsRealIncomingOfferCard() {
        val text = """
            Ближняя подача
            1,6 км · 5 мин
            (А) Алтуфьевское шоссе, 12
            (Б) проезд Кирова, 12
            Пассажир
            Принять
            ×2.80
        """.trimIndent()

        assertEquals(true, OfferDetailsParser.isIncomingOffer(text))
    }

}
