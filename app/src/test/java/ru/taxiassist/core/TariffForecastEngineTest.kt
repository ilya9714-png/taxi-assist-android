package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TariffForecastEngineTest {
    private val rates = TariffRates(
        baseFareRub = 100.0,
        tripPerKmRub = 30.0,
        tripPerMinuteRub = 5.0,
        pickupPerKmRub = 10.0,
        pickupPerMinuteRub = 2.0,
        minimumFareRub = 200.0,
        yandexCommissionRate = 0.20,
        parkCommissionRate = 0.06,
        taxRate = 0.06,
        pointBFeeRate = 0.04,
        fuelPerKmRub = 5.0,
        fixedCostPerOrderRub = 100.0
    )

    @Test fun appliesMultiplierExactlyOnceAndCalculatesNet() {
        val result = TariffForecastEngine.calculate(
            OfferRoute(
                pickupKm = 2.0,
                pickupMinutes = 6,
                tripKm = 10.0,
                tripMinutes = 20,
                multiplier = 1.85,
                tariffName = "Комфорт+"
            ),
            rates
        )
        // (100 + 10*30 + 20*5 + 2*10 + 6*2) * 1.85 = 1009.4
        assertEquals(1009.4, result.passengerFareRub, 0.001)
        assertEquals(201.88, result.yandexCommissionRub, 0.001)
        assertEquals(60.564, result.parkCommissionRub, 0.001)
        assertEquals(60.564, result.taxRub, 0.001)
        assertEquals(40.376, result.pointBFeeRub, 0.001)
        assertEquals(60.0, result.fuelRub, 0.001)
        assertEquals(100.0, result.fixedCostsRub, 0.001)
        assertEquals(486.016, result.driverNetRub, 0.001)
    }

    @Test fun refusesToForecastWhenRatesAreNotConfigured() {
        val unconfigured = rates.copy(baseFareRub = 0.0)
        assertFailsWith<IllegalArgumentException> {
            TariffForecastEngine.calculate(
                OfferRoute(2.6, 6, 10.0, 20, 1.85, "Комфорт+"),
                unconfigured
            )
        }
    }

    @Test fun includesPickupAndTripInVehicleCosts() {
        val result = TariffForecastEngine.calculate(
            OfferRoute(2.6, 6, 10.0, 20, 1.0, "Комфорт+"),
            rates
        )
        assertEquals(12.6, result.totalKm, 0.001)
        assertEquals(26, result.totalMinutes)
    }
}
