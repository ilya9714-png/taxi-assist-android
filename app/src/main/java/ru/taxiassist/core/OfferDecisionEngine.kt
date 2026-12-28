package ru.taxiassist.core

/** Deterministic order decision measured against the driver's hourly target. */
enum class OfferDecisionStatus { TAKE, SKIP, INSUFFICIENT_DATA }

data class OfferDecision(
    val status: OfferDecisionStatus,
    val netBeforeFixedVehicleCostsRub: Double?,
    val netAfterAllocatedFixedCostsRub: Double?,
    val netPerHourRub: Double?,
    val targetPerHourRub: Double,
    val reason: String
)

object OfferDecisionEngine {
    /** 8,000 ₽ per 12-hour shift = 666.67 ₽/h, rounded to 667 ₽/h. */
    const val DEFAULT_TARGET_PER_HOUR_RUB = 667.0

    fun evaluate(
        forecast: FareForecast,
        targetPerHourRub: Double = DEFAULT_TARGET_PER_HOUR_RUB
    ): OfferDecision {
        require(targetPerHourRub.isFinite() && targetPerHourRub >= 0.0)
        if (forecast.totalMinutes <= 0 ||
            !forecast.driverNetRub.isFinite() ||
            !forecast.fixedCostsRub.isFinite() ||
            forecast.fixedCostsRub < 0.0
        ) {
            return OfferDecision(
                OfferDecisionStatus.INSUFFICIENT_DATA, null,
                forecast.driverNetRub, null, targetPerHourRub,
                "Недостаточно данных о времени или расходах"
            )
        }

        // driverNetRub already includes the allocated fixed vehicle cost.
        // Add it back: the driver's 8,000 ₽ shift target is before vehicle costs.
        val netBeforeFixed = forecast.driverNetRub + forecast.fixedCostsRub
        val hourly = netBeforeFixed / forecast.totalMinutes * 60.0
        val status = if (netBeforeFixed > 0.0 && hourly >= targetPerHourRub) {
            OfferDecisionStatus.TAKE
        } else {
            OfferDecisionStatus.SKIP
        }
        val reason = when {
            netBeforeFixed <= 0.0 -> "После комиссий, налога и топлива заказ убыточен"
            hourly < targetPerHourRub ->
                "Доходность ниже цели: ${hourly.toInt()} ₽/ч при цели ${targetPerHourRub.toInt()} ₽/ч"
            else ->
                "Цель достигнута: ${hourly.toInt()} ₽/ч при цели ${targetPerHourRub.toInt()} ₽/ч"
        }
        return OfferDecision(
            status, netBeforeFixed, forecast.driverNetRub,
            hourly, targetPerHourRub, reason
        )
    }
}
