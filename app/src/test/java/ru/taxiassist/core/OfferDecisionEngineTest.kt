package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals

class OfferDecisionEngineTest {
    private fun forecast(netAfterFixed: Double, fixed: Double, minutes: Int) = FareForecast(
        passengerFareRub = 1000.0,
        yandexCommissionRub = 100.0,
        parkCommissionRub = 60.0,
        taxRub = 60.0,
        pointBFeeRub = 40.0,
        fuelRub = 50.0,
        fixedCostsRub = fixed,
        driverNetRub = netAfterFixed,
        totalKm = 10.0,
        totalMinutes = minutes
    )

    @Test fun takesWhenHourlyTargetIsMetBeforeVehicleCosts() {
        val result = OfferDecisionEngine.evaluate(forecast(800.0, 100.0, 60))
        assertEquals(OfferDecisionStatus.TAKE, result.status)
        assertEquals(900.0, result.netBeforeFixedVehicleCostsRub!!, 0.001)
        assertEquals(900.0, result.netPerHourRub!!, 0.001)
    }

    @Test fun skipsWhenHourlyTargetIsNotMet() {
        val result = OfferDecisionEngine.evaluate(forecast(400.0, 100.0, 60))
        assertEquals(OfferDecisionStatus.SKIP, result.status)
        assertEquals(500.0, result.netPerHourRub!!, 0.001)
    }

    @Test fun skipsLossMakingOrderEvenWithZeroTarget() {
        val result = OfferDecisionEngine.evaluate(forecast(-150.0, 100.0, 60), 0.0)
        assertEquals(OfferDecisionStatus.SKIP, result.status)
    }

    @Test fun reportsInsufficientDataForZeroDuration() {
        val result = OfferDecisionEngine.evaluate(forecast(500.0, 100.0, 0))
        assertEquals(OfferDecisionStatus.INSUFFICIENT_DATA, result.status)
        assertEquals(null, result.netPerHourRub)
    }

    @Test fun supportsCustomHourlyTarget() {
        val result = OfferDecisionEngine.evaluate(forecast(500.0, 100.0, 60), 500.0)
        assertEquals(OfferDecisionStatus.TAKE, result.status)
    }
}
