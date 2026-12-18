package ru.taxiassist.core

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.max
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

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

    /**
     * Refresh public passenger tariff caps and official Moscow service commission.
     * Park commission, tax, fuel and fixed shift costs remain the driver's own settings.
     */
    fun refreshPublicMoscowRates(context: Context, force: Boolean = false): Boolean {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val last = p.getLong("public_refresh_at", 0L)
        if (!force && now - last < TimeUnit.HOURS.toMillis(6)) return true
        fun fetch(url: String): String {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) TaxiAssist/1.0")
            }
            return try {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally { connection.disconnect() }
        }
        fun plain(html: String): String = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>|<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?s)<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&")
            .replace(Regex("\\s+"), " ")
        return try {
            val tariffText = plain(fetch("https://taxi.yandex.ru/moscow/tariff/comfortplus/"))
            val commissionText = plain(fetch("https://pro.yandex.ru/ru-ru/moskva/knowledge-base/service-taxi/income-diff/comission"))
            val minimum = Regex("Минимальная стоимость[^0-9]{0,100}([0-9]{2,4})\\s*₽", RegexOption.IGNORE_CASE)
                .find(tariffText)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: throw IllegalStateException("Не найдена минимальная цена тарифа")
            val perKm = Regex("Далее по городу[^0-9]{0,120}([0-9]+(?:[,.][0-9]+)?)\\s*₽\\s*/\\s*км", RegexOption.IGNORE_CASE)
                .find(tariffText)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: throw IllegalStateException("Не найдена ставка за км")
            val perMinute = Regex("Далее по городу[^0-9]{0,180}[0-9]+(?:[,.][0-9]+)?\\s*₽\\s*/\\s*км[^0-9]{0,40}([0-9]+(?:[,.][0-9]+)?)\\s*₽\\s*/\\s*мин", RegexOption.IGNORE_CASE)
                .find(tariffText)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: perKm
            val comfortSection = commissionText.substringAfter("«Комфорт»", commissionText)
            val commission = Regex("([0-9]{1,2}[,.][0-9]{2})\\s*%", RegexOption.IGNORE_CASE)
                .find(comfortSection)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                ?: 25.42
            val current = load(context) ?: return false
            val refreshed = current.copy(
                baseFareRub = minimum,
                minimumFareRub = minimum,
                tripPerKmRub = perKm,
                tripPerMinuteRub = perMinute,
                yandexCommissionRate = commission / 100.0,
                includedTripKm = 1.0,
                includedTripMinutes = 3
            )
            if (!refreshed.isConfigured()) return false
            val saved = save(context, refreshed)
            if (saved) p.edit().putLong("public_refresh_at", now)
                .putString("public_tariff_source", "Yandex Go Moscow Comfort+")
                .putString("public_commission_source", "Yandex Pro Moscow")
                .apply()
            saved
        } catch (_: Exception) {
            false
        }
    }

    fun publicRatesUpdatedAt(context: Context): Long =
        prefs(context).getLong("public_refresh_at", 0L)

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
