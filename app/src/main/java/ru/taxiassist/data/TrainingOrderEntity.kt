package ru.taxiassist.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Изолированная обучающая запись. Не является реальной поездкой и не попадает в orders. */
@Entity(tableName = "training_orders")
data class TrainingOrderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAtMillis: Long,
    val screenshotPath: String,
    val rawOcrText: String,
    val pickupAddress: String?,
    val destinationAddress: String,
    val tariff: String,
    val pickupKm: Double,
    val tripKm: Double,
    val tripMinutes: Int,
    val surgeMultiplier: Double,
    val passengerFareRub: Double,
    val yandexCommissionPercent: Double,
    val estimatedNetRub: Double
)
