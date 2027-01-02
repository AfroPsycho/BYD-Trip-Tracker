// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
abstract class TripDao {
    @Insert
    abstract suspend fun insertJourney(j: JourneyEntity): Long

    @Insert
    abstract suspend fun insertSegment(s: SegmentEntity): Long

    @Update
    abstract suspend fun updateSegment(s: SegmentEntity)

    @Insert
    abstract suspend fun insertSamples(list: List<SampleEntity>)

    @Insert
    abstract suspend fun insertMark(m: MarkEntity)

    @Query("SELECT * FROM marks WHERE segmentId IN (SELECT id FROM segments WHERE journeyId = :journeyId) ORDER BY tMs ASC")
    abstract suspend fun marksOf(journeyId: Long): List<MarkEntity>

    /** Finished drives about which something is still to be worked out, the newest first. */
    @Query("SELECT * FROM segments WHERE open = 0 AND (brakes IS NULL OR startPlace IS NULL OR endPlace IS NULL OR (sentry IS NULL AND endMs > :since)) ORDER BY startMs DESC")
    abstract suspend fun unfilled(since: Long): List<SegmentEntity>

    @Query("UPDATE segments SET brakes = :brakes, launches = :launches WHERE id = :id")
    abstract suspend fun setStyle(id: Long, brakes: Int, launches: Int)

    @Query("UPDATE segments SET startPlace = :place WHERE id = :id")
    abstract suspend fun setStartPlace(id: Long, place: String)

    @Query("UPDATE segments SET endPlace = :place WHERE id = :id")
    abstract suspend fun setEndPlace(id: Long, place: String)

    @Query("UPDATE segments SET sentry = :on WHERE id = :id")
    abstract suspend fun setSentry(id: Long, on: Boolean)

    @Query("SELECT * FROM journeys")
    abstract fun observeJourneys(): Flow<List<JourneyEntity>>

    @Query("SELECT * FROM segments ORDER BY startMs ASC")
    abstract fun observeSegments(): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE journeyId = :journeyId ORDER BY startMs ASC")
    abstract suspend fun segmentsOf(journeyId: Long): List<SegmentEntity>

    @Query("SELECT journeyId FROM segments WHERE id = :segmentId")
    abstract suspend fun journeyOf(segmentId: Long): Long?

    @Query("SELECT * FROM samples WHERE segmentId = :segmentId ORDER BY tMs ASC")
    abstract suspend fun samplesOf(segmentId: Long): List<SampleEntity>

    @Query("SELECT * FROM segments WHERE open = 1 ORDER BY startMs DESC LIMIT 1")
    abstract suspend fun openSegment(): SegmentEntity?

    /** The last finished drive: the car should still be where it ended. */
    @Query("SELECT * FROM segments WHERE open = 0 ORDER BY endMs DESC LIMIT 1")
    abstract suspend fun lastClosedSegment(): SegmentEntity?

    @Query("SELECT * FROM segments ORDER BY startMs ASC")
    abstract suspend fun allSegments(): List<SegmentEntity>

    @Query("DELETE FROM samples WHERE segmentId = :segmentId AND tMs > :afterMs")
    abstract suspend fun deleteSamplesAfter(segmentId: Long, afterMs: Long)

    @Query("UPDATE segments SET journeyId = :to WHERE journeyId = :from")
    abstract suspend fun moveSegments(from: Long, to: Long)

    @Query("UPDATE segments SET journeyId = :to WHERE id = :segmentId")
    abstract suspend fun moveSegment(segmentId: Long, to: Long)

    @Query("DELETE FROM journeys WHERE id = :id")
    abstract suspend fun deleteJourney(id: Long)

    /** Puts every segment of [others] into [keep]. Nothing is deleted except the emptied journeys. */
    @Transaction
    open suspend fun mergeInto(keep: Long, others: List<Long>) {
        for (o in others) {
            if (o == keep) continue
            moveSegments(o, keep)
            deleteJourney(o)
        }
    }

    /** Takes some segments out of a journey into one of their own. Returns its id. */
    @Transaction
    open suspend fun splitOff(segmentIds: List<Long>, nowMs: Long): Long {
        val nj = insertJourney(JourneyEntity(createdMs = nowMs))
        for (id in segmentIds) moveSegment(id, nj)
        return nj
    }

    /** Gives every segment but the first its own journey again. */
    @Transaction
    open suspend fun unmerge(journeyId: Long, nowMs: Long) {
        val segs = segmentsOf(journeyId)
        for (s in segs.drop(1)) {
            val nj = insertJourney(JourneyEntity(createdMs = nowMs))
            moveSegment(s.id, nj)
        }
    }
}
