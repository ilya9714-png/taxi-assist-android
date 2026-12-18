package ru.taxiassist.core

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.max

/**
 * Editable local tariff model. Rates must be calibrated from the driver's actual Yandex tariff.
 * This is a forecast, not an official Yandex quote.
 */
data class TariffRates(
    val baseFareRub: Double,
    val tripPerKmRub: Double,
    val tripPerMinuteRub: Double,
    val pickupPerKmRub: Double,
    val pickupPerMinuteRub: Double,
    val minimumFareRub: Double,
    val yandexCommissionRate: Double,
    val parkCommissionRate: Double = 0.06,
    val taxRate: Double = 0.06,
    val pointBFeeRate: Double = 0.04,
    val fuelPerKmRub: Double = 1700.0 / 300.0,
    val fixedCostPerOrderRub: Double = 423.0,
    val includedTripKm: Double = 0.0,
    val includedTripMinutes: Int = 0
) {
    fun isConfigured(): Boolean =
        baseFareRub > 0.0 && tripPerKmRub > 0.0 &&
            tripPerMinuteRub >= 0.0 && minimumFareRub > 0.0 &&
            yandexCommissionRate in 0.0..0.5 &&
            parkCommissionRate in 0.0..0.5 && taxRate in 0.0..0.2 &&
            pointBFeeRate in 0.0..0.2 && fuelPerKmRub >= 0.0 &&
            fixedCostPerOrderRub >= 0.0 && includedTripKm >= 0.0 && includedTripMinutes >= 0 &&
            listOf(baseFareRub, tripPerKmRub, tripPerMinuteRub, pickupPerKmRub,
                pickupPerMinuteRub, minimumFareRub, yandexCommissionRate,
                parkCommissionRate, taxRate, pointBFeeRate, fuelPerKmRub,
                fixedCostPerOrderRub, includedTripKm.toDouble()).all { it.isFinite() && it >= 0.0 }
}

data class OfferRoute(
    val pickupKm: Double,
    val pickupMinutes: Int,
    val tripKm: Double,
    val tripMinutes: Int,
    val multiplier: Double,
    val tariffName: String,
    val paidPickupRub: Double = 0.0
) {
    init {
        require(pickupKm >= 0.0 && tripKm > 0.0)
        require(pickupMinutes >= 0 && tripMinutes > 0)
        require(multiplier > 0.0)
        require(paidPickupRub >= 0.0)
    }
}

data class FareForecast(
    val passengerFareRub: Double,
    val yandexCommissionRub: Double,
    val parkCommissionRub: Double,
    val taxRub: Double,
    val pointBFeeRub: Double,
    val fuelRub: Double,
    val fixedCostsRub: Double,
    val driverNetRub: Double,
    val totalKm: Double,
    val totalMinutes: Int
)

object TariffForecastEngine {
    fun calculate(route: OfferRoute, rates: TariffRates): FareForecast {
        require(rates.isConfigured()) { "Tariff rates are not configured" }
        val tripBase = rates.baseFareRub +
            max(0.0, route.tripKm - rates.includedTripKm) * rates.tripPerKmRub +
            max(0, route.tripMinutes - rates.includedTripMinutes) * rates.tripPerMinuteRub +
            route.pickupKm * rates.pickupPerKmRub +
            route.pickupMinutes * rates.pickupPerMinuteRub
        // Multiplier is applied exactly once to the fare component.
        val fare = max(rates.minimumFareRub, tripBase * route.multiplier) + route.paidPickupRub
        val yandex = fare * rates.yandexCommissionRate
        val park = fare * rates.parkCommissionRate
        val tax = fare * rates.taxRate
        val pointB = fare * rates.pointBFeeRate
        val totalKm = route.pickupKm + route.tripKm
        val totalMinutes = route.pickupMinutes + route.tripMinutes
        val fuel = totalKm * rates.fuelPerKmRub
        val net = fare - yandex - park - tax - pointB - fuel - rates.fixedCostPerOrderRub
        return FareForecast(
            passengerFareRub = fare,
            yandexCommissionRub = yandex,
            parkCommissionRub = park,
            taxRub = tax,
            pointBFeeRub = pointB,
            fuelRub = fuel,
            fixedCostsRub = rates.fixedCostPerOrderRub,
            driverNetRub = net,
            totalKm = totalKm,
            totalMinutes = totalMinutes
        )
    }
}

/** Local-only settings shared by the app UI and accessibility service. */
object TariffRateStore {
    private const val PREFS = "taxi_tariff_forecast"
    private const val PREFIX = "rate_"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): TariffRates? {
        val p = prefs(context)
        if (!p.getBoolean("configured", false)) {
            // Official Yandex Go Moscow Comfort+ passenger tariff: 269 ₽ includes 1 km and 3 min;
            // subsequent distance/time are capped at 18 ₽/km and 18 ₽/min.
            // These are passenger-facing public maxima, not a guaranteed driver payout.
            return TariffRates(
                baseFareRub = 269.0, tripPerKmRub = 18.0, tripPerMinuteRub = 18.0,
                pickupPerKmRub = 0.0, pickupPerMinuteRub = 0.0, minimumFareRub = 269.0,
                yandexCommissionRate = 0.2542, parkCommissionRate = 0.06,
                taxRate = 0.06, pointBFeeRate = 0.04,
                fuelPerKmRub = 1700.0 / 300.0, fixedCostPerOrderRub = 423.0,
                includedTripKm = 1.0, includedTripMinutes = 3
            )
        }
        return TariffRates(
            baseFareRub = p.getFloat(PREFIX + "base", 0f).toDouble(),
            tripPerKmRub = p.getFloat(PREFIX + "km", 0f).toDouble(),
            tripPerMinuteRub = p.getFloat(PREFIX + "minute", 0f).toDouble(),
            pickupPerKmRub = p.getFloat(PREFIX + "pickup_km", 0f).toDouble(),
            pickupPerMinuteRub = p.getFloat(PREFIX + "pickup_minute", 0f).toDouble(),
            minimumFareRub = p.getFloat(PREFIX + "minimum", 0f).toDouble(),
            yandexCommissionRate = p.getFloat(PREFIX + "yandex", 0f).toDouble(),
            parkCommissionRate = p.getFloat(PREFIX + "park", 0.06f).toDouble(),
            taxRate = p.getFloat(PREFIX + "tax", 0.06f).toDouble(),
            pointBFeeRate = p.getFloat(PREFIX + "point_b", 0.04f).toDouble(),
            fuelPerKmRub = p.getFloat(PREFIX + "fuel", (1700.0 / 300.0).toFloat()).toDouble(),
            fixedCostPerOrderRub = p.getFloat(PREFIX + "fixed", 423f).toDouble(),
            includedTripKm = p.getFloat(PREFIX + "included_km", 0f).toDouble(),
            includedTripMinutes = p.getInt(PREFIX + "included_minutes", 0)
        )
    }

    fun save(context: Context, rates: TariffRates): Boolean {
        if (!rates.isConfigured()) return false
        return prefs(context).edit()
            .putBoolean("configured", true)
            .putFloat(PREFIX + "base", rates.baseFareRub.toFloat())
            .putFloat(PREFIX + "km", rates.tripPerKmRub.toFloat())
            .putFloat(PREFIX + "minute", rates.tripPerMinuteRub.toFloat())
            .putFloat(PREFIX + "pickup_km", rates.pickupPerKmRub.toFloat())
            .putFloat(PREFIX + "pickup_minute", rates.pickupPerMinuteRub.toFloat())
            .putFloat(PREFIX + "minimum", rates.minimumFareRub.toFloat())
            .putFloat(PREFIX + "yandex", rates.yandexCommissionRate.toFloat())
            .putFloat(PREFIX + "park", rates.parkCommissionRate.toFloat())
            .putFloat(PREFIX + "tax", rates.taxRate.toFloat())
            .putFloat(PREFIX + "point_b", rates.pointBFeeRate.toFloat())
            .putFloat(PREFIX + "fuel", rates.fuelPerKmRub.toFloat())
            .putFloat(PREFIX + "fixed", rates.fixedCostPerOrderRub.toFloat())
            .putFloat(PREFIX + "included_km", rates.includedTripKm.toFloat())
            .putInt(PREFIX + "included_minutes", rates.includedTripMinutes)
            .commit()
    }
}
