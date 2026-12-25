// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [JourneyEntity::class, SegmentEntity::class, SampleEntity::class],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tripDao(): TripDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** 0.2 adds the remaining range. Trips recorded with 0.1 are kept, without a range. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE segments ADD COLUMN rangeFromKm REAL")
                db.execSQL("ALTER TABLE segments ADD COLUMN rangeToKm REAL")
                db.execSQL("ALTER TABLE samples ADD COLUMN evRangeKm REAL")
                db.execSQL("ALTER TABLE samples ADD COLUMN fuelRangeKm REAL")
            }
        }

        /** 0.3 adds the fuel gauge, to see what was filled up during a break. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE segments ADD COLUMN fuelFromPct REAL")
                db.execSQL("ALTER TABLE segments ADD COLUMN fuelToPct REAL")
                db.execSQL("ALTER TABLE samples ADD COLUMN fuelPct REAL")
            }
        }

        /** 0.5 adds the electric and hybrid kilometres of a drive. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE segments ADD COLUMN evKm REAL")
                db.execSQL("ALTER TABLE segments ADD COLUMN hevKm REAL")
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "trips.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }
                })
                .build()
                .also { instance = it }
        }
    }
}
