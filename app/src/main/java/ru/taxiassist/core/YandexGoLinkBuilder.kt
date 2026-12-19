package ru.taxiassist.core

import android.content.Context
import android.location.Geocoder
import android.os.Build
import android.net.Uri
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Builds a documented Yandex Go route deep link from two human-readable addresses.
 * This only opens the public Yandex Go route screen; it does not fetch or fabricate a fare.
 */
object YandexGoLinkBuilder {
    fun build(context: Context, originAddress: String, destinationAddress: String, tariff: String): String {
        val geocoder = Geocoder(context.applicationContext, Locale("ru", "RU"))
        val origin = geocode(geocoder, originAddress)
        val destination = geocode(geocoder, destinationAddress)
        val tariffClass = when {
            tariff.contains("комфорт+", ignoreCase = true) || tariff.contains("comfortplus", ignoreCase = true) -> "comfortplus"
            tariff.contains("комфорт", ignoreCase = true) || tariff.contains("comfort", ignoreCase = true) -> "comfort"
            else -> "econom"
        }
        return Uri.parse("https://3.redirect.appmetrica.yandex.com/route").buildUpon()
            .appendQueryParameter("start-lat", origin.latitude.toString())
            .appendQueryParameter("start-lon", origin.longitude.toString())
            .appendQueryParameter("end-lat", destination.latitude.toString())
            .appendQueryParameter("end-lon", destination.longitude.toString())
            .appendQueryParameter("tariffClass", tariffClass)
            .appendQueryParameter("ref", "taxiassist")
            .appendQueryParameter("appmetrica_tracking_id", "1178268795219780156")
            .appendQueryParameter("lang", "ru")
            .build().toString()
    }

    @Suppress("DEPRECATION")
    private fun geocode(geocoder: Geocoder, query: String): android.location.Address {
        val matches = if (Build.VERSION.SDK_INT >= 33) {
            var result: List<android.location.Address>? = null
            val latch = CountDownLatch(1)
            geocoder.getFromLocationName(query, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<android.location.Address>) {
                    result = addresses
                    latch.countDown()
                }
                override fun onError(errorMessage: String?) {
                    latch.countDown()
                }
            })
            check(latch.await(10, TimeUnit.SECONDS)) { "Истекло время поиска адреса: $query" }
            result
        } else {
            geocoder.getFromLocationName(query, 1)
        }
        return matches?.firstOrNull()
            ?: throw IllegalArgumentException("Не найден адрес: $query")
    }
}
