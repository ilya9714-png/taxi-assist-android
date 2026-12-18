package ru.taxiassist.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TrainingOrderDao {
    @Insert
    suspend fun insert(order: TrainingOrderEntity)

    @Query("SELECT * FROM training_orders ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<TrainingOrderEntity>>

    @Query("SELECT COUNT(*) FROM training_orders")
    suspend fun count(): Int
}
