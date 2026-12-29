package com.squid.orbit.feature.money.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [Account::class, Category::class, Budget::class, Txn::class, Commitment::class, CommitmentPayment::class],
    version = 7,
    exportSchema = false,
)
@TypeConverters(MoneyConverters::class)
abstract class MoneyDatabase : RoomDatabase() {

    abstract fun commitments(): CommitmentDao
    abstract fun moneyDao(): MoneyDao

    companion object {
        @Volatile
        private var instance: MoneyDatabase? = null

        fun get(context: Context): MoneyDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MoneyDatabase::class.java,
                    "orbit-money.db",
                )
                    // No destructive fallback: this database holds real records.
                    // Every version bump ships a Migration in MoneyMigrations.kt.
                    .addMigrations(*MoneyMigrations)
                    .build()
                    .also { instance = it }
            }
    }
}
