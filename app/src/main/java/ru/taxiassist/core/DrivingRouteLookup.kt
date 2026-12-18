package ru.taxiassist.core

import android.content.Context
import android.location.Geocoder
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

data class DrivingRoute(val distanceKm: Double, val durationMinutes: Int)

/**
 * Prototype route lookup: Android Geocoder resolves street addresses, then OSRM returns
 * approximate driving distance/time. Coordinates, not raw address strings, are sent to OSRM.
 * The public OSRM demo endpoint is best-effort and must be replaced or self-hosted for production.
 */
object DrivingRouteLookup {
    private val executor = Executors.newSingleThreadExecutor()

    fun estimate(
        context: Context,
        originAddress: String,
        destinationAddress: String,
        onResult: (Result<DrivingRoute>) -> Unit
    ) {
        executor.execute {
            val result = runCatching {
                val geocoder = Geocoder(context.applicationContext, Locale("ru", "RU"))
                val origin = geocode(geocoder, originAddress)
                val destination = geocode(geocoder, destinationAddress)
                val url = String.format(
                    Locale.US,
                    "https://router.project-osrm.org/route/v1/driving/%f,%f;%f,%f?overview=false",
                    origin.longitude, origin.latitude, destination.longitude, destination.latitude
                )
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "TaxiAssist-Android/0.5")
                }
                try {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(response)
                    val routes = json.optJSONArray("routes")
                        ?: throw IllegalStateException("Маршрут не найден")
                    if (routes.length() == 0) throw IllegalStateException("Маршрут не найден")
                    val route = routes.getJSONObject(0)
                    val km = route.getDouble("distance") / 1000.0
                    val minutes = kotlin.math.ceil(route.getDouble("duration") / 60.0).toInt()
                    if (!km.isFinite() || km <= 0.0 || minutes <= 0) {
                        throw IllegalStateException("Некорректная длина маршрута")
                    }
                    DrivingRoute(km, minutes)
                } finally {
                    connection.disconnect()
                }
            }
            onResult(result)
        }
    }

    @Suppress("DEPRECATION")
    private fun geocode(geocoder: Geocoder, address: String): android.location.Address {
        val matches = if (Build.VERSION.SDK_INT >= 33) {
            var callbackResult: List<android.location.Address>? = null
            val latch = java.util.concurrent.CountDownLatch(1)
            geocoder.getFromLocationName(address, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<android.location.Address>) {
                    callbackResult = addresses
                    latch.countDown()
                }
                override fun onError(errorMessage: String?) {
                    latch.countDown()
                }
            })
            if (!latch.await(8, java.util.concurrent.TimeUnit.SECONDS)) {
                throw IllegalStateException("Истекло время геокодирования адреса")
            }
            callbackResult
        } else {
            geocoder.getFromLocationName(address, 1)
        }
        return matches?.firstOrNull()
            ?: throw IllegalStateException("Не удалось найти адрес: $address")
    }
}
