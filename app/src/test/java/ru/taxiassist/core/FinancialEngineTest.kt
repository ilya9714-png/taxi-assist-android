package ru.taxiassist.core

import kotlin.test.Test
import kotlin.test.assertEquals

class FinancialEngineTest {
    @Test fun calculatesAllExplicitCostsWithoutDoubleCounting() {
        val settings = ShiftCostSettings(plannedOrdersPerShift = 10)
        val result = FinancialEngine.calculate(
            OrderFinancialInput(
                driverAccrualBeforeListedDeductionsRub = 3000.0,
                passengerFareRub = 4000.0,
                yandexCommissionRub = 500.0,
                parkCommissionRub = 0.0,
                taxRub = 180.0,
                totalVehicleKm = 30.0,
                settings = settings
            )
        )
        assertEquals(2320.0, result.driverAccrualAfterListedDeductionsRub, 0.001)
        assertEquals(160.0, result.destinationOpenFeeRub, 0.001)
        assertEquals(170.0, result.fuelCostRub, 0.001)
        assertEquals(423.0, result.allocatedFixedCostsRub, 0.001)
        assertEquals(1567.0, result.netProfitRub, 0.001)
    }
}
