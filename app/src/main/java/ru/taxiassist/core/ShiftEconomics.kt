package ru.taxiassist.core

/** Расходы и удержания задаются суммами, а не процентами с неподтверждённой базой. */
data class ShiftCostSettings(
    val rentRub: Double = 3500.0,
    val parkFixedRub: Double = 290.0,
    val insuranceRub: Double = 440.0,
    val fuelCostPerKmRub: Double = 1700.0 / 300.0,
    val destinationOpenFeeRate: Double = 0.04,
    val plannedOrdersPerShift: Int
) {
    init {
        require(rentRub >= 0 && parkFixedRub >= 0 && insuranceRub >= 0)
        require(fuelCostPerKmRub >= 0)
        require(destinationOpenFeeRate in 0.0..1.0)
        require(plannedOrdersPerShift > 0)
    }

    val fixedShiftCostsRub: Double get() = rentRub + parkFixedRub + insuranceRub
    val fixedCostPerOrderRub: Double get() = fixedShiftCostsRub / plannedOrdersPerShift
}

data class OrderFinancialInput(
    /** Начисление до перечисленных ниже удержаний. Если отчёт уже показывает сумму после удержания — укажите 0 для этого удержания. */
    val driverAccrualBeforeListedDeductionsRub: Double,
    val passengerFareRub: Double,
    val yandexCommissionRub: Double = 0.0,
    val parkCommissionRub: Double = 0.0,
    val taxRub: Double = 0.0,
    /** Подача + поездка, если оба участка входят в фактический пробег автомобиля. */
    val totalVehicleKm: Double,
    val settings: ShiftCostSettings
) {
    init {
        listOf(driverAccrualBeforeListedDeductionsRub, passengerFareRub,
            yandexCommissionRub, parkCommissionRub, taxRub, totalVehicleKm)
            .forEach { require(it >= 0.0 && it.isFinite()) }
    }
}

data class OrderFinancialResult(
    val driverAccrualAfterListedDeductionsRub: Double,
    val destinationOpenFeeRub: Double,
    val fuelCostRub: Double,
    val allocatedFixedCostsRub: Double,
    val netProfitRub: Double,
    val netProfitPerHourRub: Double? = null
)

object FinancialEngine {
    fun calculate(input: OrderFinancialInput): OrderFinancialResult {
        val destinationFee = input.passengerFareRub * input.settings.destinationOpenFeeRate
        val fuel = input.totalVehicleKm * input.settings.fuelCostPerKmRub
        val accrual = input.driverAccrualBeforeListedDeductionsRub -
            input.yandexCommissionRub - input.parkCommissionRub - input.taxRub
        val net = accrual - destinationFee - fuel - input.settings.fixedCostPerOrderRub
        return OrderFinancialResult(
            driverAccrualAfterListedDeductionsRub = accrual,
            destinationOpenFeeRub = destinationFee,
            fuelCostRub = fuel,
            allocatedFixedCostsRub = input.settings.fixedCostPerOrderRub,
            netProfitRub = net
        )
    }
}
