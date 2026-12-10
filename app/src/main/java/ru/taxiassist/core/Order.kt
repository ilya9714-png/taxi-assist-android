package ru.taxiassist.core

import java.time.Instant
import java.util.UUID

enum class OrderStatus {
    OFFERED, ACCEPTED, SKIPPED, EXPIRED,
    CANCELLED_BY_DRIVER, CANCELLED_BY_RIDER, COMPLETED, UNKNOWN
}

enum class AmountSource { OCR, MANUAL, YANDEX_GO, PARK_REPORT, MODEL_ESTIMATE }

data class MoneyValue(
    val amountRub: Double,
    val source: AmountSource,
    val capturedAt: Instant = Instant.now()
) {
    init { require(amountRub >= 0.0 && amountRub.isFinite()) }
}

data class OrderRecord(
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Instant = Instant.now(),
    val status: OrderStatus = OrderStatus.OFFERED,
    val tariff: String? = null,
    val pickupAddress: String? = null,
    val destinationAddress: String? = null,
    val pickupKm: Double? = null,
    val pickupMinutes: Int? = null,
    val tripKm: Double? = null,
    val tripMinutes: Int? = null,
    val passengerFareForecast: MoneyValue? = null,
    val passengerFareActual: MoneyValue? = null,
    val yandexGoPassengerQuote: MoneyValue? = null,
    val driverAccrualForecast: MoneyValue? = null,
    val driverAccrualActual: MoneyValue? = null,
    val priorityBefore: Int? = null,
    val priorityAfter: Int? = null,
    val rawOcrText: String? = null,
    val screenshotPath: String? = null,
    val notes: String? = null
) {
    init {
        require(pickupKm == null || pickupKm >= 0.0)
        require(tripKm == null || tripKm >= 0.0)
        require(pickupMinutes == null || pickupMinutes >= 0)
        require(tripMinutes == null || tripMinutes >= 0)
    }
}
