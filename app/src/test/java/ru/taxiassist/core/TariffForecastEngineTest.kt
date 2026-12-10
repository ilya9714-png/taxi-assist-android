package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TariffForecastEngineTest {
    @Test fun forecastsThreeTariffsFromKnownRoute() {
        val economy = TariffForecastEngine.calculate(TariffForecastInput(10.0, 20.0, TaxiTariff.ECONOMY))
        val comfort = TariffForecastEngine.calculate(TariffForecastInput(10.0, 20.0, TaxiTariff.COMFORT))
        val plus = TariffForecastEngine.calculate(TariffForecastInput(10.0, 20.0, TaxiTariff.COMFORT_PLUS))
        assertEquals(390.0, economy.estimatedPassengerFareRub, 0.001)
        assertEquals(450.0, comfort.estimatedPassengerFareRub, 0.001)
        assertEquals(540.0, plus.estimatedPassengerFareRub, 0.001)
    }

    @Test fun appliesSurgeAndDestinationExtraSeparately() {
        val result = TariffForecastEngine.calculate(
            TariffForecastInput(10.0, 20.0, TaxiTariff.ECONOMY, 1.9, 540.0)
        )
        assertEquals(1281.0, result.estimatedPassengerFareRub, 0.001)
    }

    @Test fun parsesOfferMetadataFromTelegramLikeText() {
        val parsed = OfferDetailsParser.parse(
            "400 м · 2 мин\nТочка А: Пятницкое шоссе, 11\nТочка Б: Коммунарка\n×1.90\nКэф в точке Б: +540 ₽\nТариф: ЭКО"
        )
        assertEquals(1.9, parsed.surgeMultiplier)
        assertEquals(540.0, parsed.destinationSurchargeRub)
        assertEquals(TaxiTariff.ECONOMY, parsed.tariff)
        assertEquals(0.4, parsed.pickupKm)
        assertEquals(2, parsed.pickupMinutes)
        assertNull(parsed.explicitFareRub)
    }
}
