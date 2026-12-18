package ru.taxiassist.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OrderDao {
    @Insert
    suspend fun insert(order: OrderEntity)

    @Query("SELECT * FROM orders ORDER BY createdAtMillis DESC")
    fun observeRecent(): Flow<List<OrderEntity>>

    @Query("SELECT * FROM orders ORDER BY createdAtMillis DESC")
    suspend fun getAll(): List<OrderEntity>

    @Query("SELECT COUNT(*) FROM orders")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM orders WHERE status = 'OFFERED' AND passengerFareRub = :fareRub AND createdAtMillis >= :sinceMillis")
    suspend fun countRecentMatchingOffers(fareRub: Double, sinceMillis: Long): Int
}
