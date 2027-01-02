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
    entities = [JourneyEntity::class, SegmentEntity::class, SampleEntity::class, MarkEntity::class],
    version = 6,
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

        /** 0.6.1 adds what ties video to a drive, and the marks for hard braking and knocks. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE samples ADD COLUMN upMs INTEGER")
                db.execSQL("ALTER TABLE samples ADD COLUMN boot INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `marks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `segmentId` INTEGER NOT NULL, " +
                        "`tMs` INTEGER NOT NULL, `kind` TEXT NOT NULL, `strength` REAL, " +
                        "FOREIGN KEY(`segmentId`) REFERENCES `segments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_marks_segmentId` ON `marks` (`segmentId`)")
            }
        }

        /** 0.7 adds where a drive began and ended, how it was driven, and whether sentry watched afterwards. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE segments ADD COLUMN startPlace TEXT")
                db.execSQL("ALTER TABLE segments ADD COLUMN endPlace TEXT")
                db.execSQL("ALTER TABLE segments ADD COLUMN brakes INTEGER")
                db.execSQL("ALTER TABLE segments ADD COLUMN launches INTEGER")
                db.execSQL("ALTER TABLE segments ADD COLUMN sentry INTEGER")
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "trips.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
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
