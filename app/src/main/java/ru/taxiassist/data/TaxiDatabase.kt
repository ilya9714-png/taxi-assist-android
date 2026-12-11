package ru.taxiassist.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [OrderEntity::class, TrainingOrderEntity::class], version = 5, exportSchema = false)
abstract class TaxiDatabase : RoomDatabase() {
    abstract fun orderDao(): OrderDao\n    abstract fun trainingOrderDao(): TrainingOrderDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE orders ADD COLUMN yandexCommissionRub REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE orders ADD COLUMN parkCommissionRub REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE orders ADD COLUMN taxRub REAL NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE orders ADD COLUMN tariff TEXT")
                db.execSQL("ALTER TABLE orders ADD COLUMN pickupAddress TEXT")
                db.execSQL("ALTER TABLE orders ADD COLUMN destinationAddress TEXT")
                db.execSQL("ALTER TABLE orders ADD COLUMN pickupLat REAL")
                db.execSQL("ALTER TABLE orders ADD COLUMN pickupLon REAL")
                db.execSQL("ALTER TABLE orders ADD COLUMN destinationLat REAL")
                db.execSQL("ALTER TABLE orders ADD COLUMN destinationLon REAL")
                db.execSQL("ALTER TABLE orders ADD COLUMN pickupKm REAL")
                db.execSQL("ALTER TABLE orders ADD COLUMN pickupMinutes INTEGER")
                db.execSQL("ALTER TABLE orders ADD COLUMN tripKm REAL")
                db.execSQL("ALTER TABLE orders ADD COLUMN tripMinutes INTEGER")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE orders ADD COLUMN surgeMultiplier REAL NOT NULL DEFAULT 1.0")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS training_orders (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    createdAtMillis INTEGER NOT NULL,
                    screenshotPath TEXT NOT NULL,
                    rawOcrText TEXT NOT NULL,
                    pickupAddress TEXT,
                    destinationAddress TEXT NOT NULL,
                    tariff TEXT NOT NULL,
                    pickupKm REAL NOT NULL,
                    tripKm REAL NOT NULL,
                    tripMinutes INTEGER NOT NULL,
                    surgeMultiplier REAL NOT NULL,
                    passengerFareRub REAL NOT NULL,
                    yandexCommissionPercent REAL NOT NULL,
                    estimatedNetRub REAL NOT NULL
                )""".trimIndent())
            }
        }

        @Volatile private var INSTANCE: TaxiDatabase? = null

        fun get(context: Context): TaxiDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TaxiDatabase::class.java,
                    "taxi-assist.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { INSTANCE = it }
            }
    }
}
