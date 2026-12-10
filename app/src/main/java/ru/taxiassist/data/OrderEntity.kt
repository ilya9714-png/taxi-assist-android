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
    val status: String = "COMPLETED"
)
