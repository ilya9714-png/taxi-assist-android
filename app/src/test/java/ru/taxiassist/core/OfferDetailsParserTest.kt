package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfferDetailsParserTest {
    @Test
    fun parsesRussianYandexOfferCardWithCyrillicAddresses() {
        val text = """
            2,1 км · 5 мин
            A
            Дмитровское шоссе, 51к1
            Б
            Дмитровское шоссе, 88к2
            Пассажир
            ★ 5.00
        """.trimIndent()

        val offer = OfferDetailsParser.parse(text)

        assertEquals(2.1, offer.pickupKm)
        assertEquals(5, offer.pickupMinutes)
        assertTrue(offer.pickupAddress.orEmpty().contains("Дмитровское шоссе"))
        assertTrue(offer.destinationAddress.orEmpty().contains("88к2"))
        assertEquals(null, offer.surgeMultiplier)
    }
}
