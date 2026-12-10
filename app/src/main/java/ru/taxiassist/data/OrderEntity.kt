package ru.taxiassist.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "orders")
data class OrderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAtMillis: Long,
    val passengerFareRub: Double?,
    val driverAccrualRub: Double?,
    val totalVehicleKm: Double?,
    val status: String = "COMPLETED",
    val yandexCommissionRub: Double = 0.0,
    val parkCommissionRub: Double = 0.0,
    val taxRub: Double = 0.0,
    val tariff: String? = null,
    val pickupAddress: String? = null,
    val destinationAddress: String? = null,
    val pickupLat: Double? = null,
    val pickupLon: Double? = null,
    val destinationLat: Double? = null,
    val destinationLon: Double? = null,
    val pickupKm: Double? = null,
    val pickupMinutes: Int? = null,
    val tripKm: Double? = null,
    val tripMinutes: Int? = null,
    val surgeMultiplier: Double = 1.0
)
