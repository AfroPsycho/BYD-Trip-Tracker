// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.data

import android.content.Context
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.DriveStyle
import io.github.afropsycho.bydtriptracker.core.JourneyBrief
import io.github.afropsycho.bydtriptracker.core.Merge
import io.github.afropsycho.bydtriptracker.core.Parking
import io.github.afropsycho.bydtriptracker.core.Refill
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.core.Timeline
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** A journey as shown in the list: its segments in time order and their sums. */
data class JourneyItem(
    val id: Long,
    val segments: List<SegmentEntity>,
) {
    val startMs: Long get() = segments.first().startMs
    val endMs: Long get() = segments.last().endMs
    val isOpen: Boolean get() = segments.any { it.open }
    val isMerged: Boolean get() = segments.size > 1
    val stats: Stats get() = segments.map { it.toStats() }.reduce { a, b -> a + b }
    /** Null until it was counted for every part. */
    val style: DriveStyle?
        get() = segments.map { DriveStyle(it.brakes ?: return null, it.launches ?: return null) }.reduce { a, b -> a + b }
    val score: Int? get() = style?.score(segments.sumOf { it.distanceM })
    val brief: JourneyBrief
        get() = JourneyBrief(
            id = id,
            startMs = startMs,
            endMs = endMs,
            startLat = segments.first().startLat,
            startLon = segments.first().startLon,
            endLat = segments.last().endLat,
            endLon = segments.last().endLon,
        )
}

/** A stop during which the battery was charged or the tank filled. */
data class RefillStop(val startMs: Long, val endMs: Long, val refill: Refill, val lat: Double, val lon: Double)

class Repository(context: Context) {
    private val dao = AppDatabase.get(context).tripDao()

    /** Newest first. Journeys without segments (should not exist) are left out. */
    val journeys: Flow<List<JourneyItem>> =
        combine(dao.observeJourneys(), dao.observeSegments()) { js, segs ->
            val byJourney = segs.groupBy { it.journeyId }
            js.mapNotNull { j -> byJourney[j.id]?.let { JourneyItem(j.id, it.sortedBy { s -> s.startMs }) } }
                .sortedByDescending { it.startMs }
        }

    /** Charging and filling up between any two drives, merged or not. Newest first. */
    val refills: Flow<List<RefillStop>> = dao.observeSegments().map { segs ->
        segs.sortedBy { it.startMs }.zipWithNext { a, b ->
            RefillStop(a.endMs, b.startMs, Refill(a.batteryToPct, b.batteryFromPct, a.fuelToPct, b.fuelFromPct), a.endLat, a.endLon)
        }.filter { !it.refill.isEmpty && it.endMs >= it.startMs }.reversed()
    }

    /** What the battery lost at every stop long enough to tell. Newest first. */
    val parkings: Flow<List<Parking>> = dao.observeSegments().map { segs ->
        segs.sortedBy { it.startMs }.zipWithNext { a, b -> Parking.of(a.endMs, b.startMs, a.batteryToPct, b.batteryFromPct, a.sentry) }
            .filterNotNull().reversed()
    }

    /** The last finished drive, to compare with what the car says now. */
    val lastDrive: Flow<SegmentEntity?> = dao.observeSegments().map { segs -> segs.filter { !it.open }.maxByOrNull { it.endMs } }

    suspend fun journey(id: Long): JourneyItem? =
        dao.segmentsOf(id).takeIf { it.isNotEmpty() }?.let { JourneyItem(id, it) }

    /** Reads all samples of a journey and lays them out for the timeline. Call off the main thread. */
    suspend fun loadTimeline(journeyId: Long): Timeline =
        Timeline(dao.segmentsOf(journeyId).map { s -> dao.samplesOf(s.id).map { it.toFix() } })

    suspend fun marks(journeyId: Long): List<MarkEntity> = dao.marksOf(journeyId)

    /** The finished journey right before [journeyId], when the two look like one trip and nobody said no. */
    suspend fun mergeCandidateFor(journeyId: Long, prefs: Prefs): JourneyItem? {
        val closed = dao.allSegments().groupBy { it.journeyId }
            .map { (id, segs) -> JourneyItem(id, segs) }
            .filter { !it.isOpen }
        val dismissed = prefs.dismissedMerges
        val hit = Merge.suggest(
            closed.map { it.brief },
            maxGapMs = prefs.mergeGapHours * 3_600_000L,
            maxDistanceM = prefs.mergeDistanceM.toDouble(),
        ).firstOrNull { it.secondId == journeyId && Prefs.mergeKey(it.firstId, it.secondId) !in dismissed }
        return hit?.let { h -> closed.firstOrNull { it.id == h.firstId } }
    }

    /** Merges two finished journeys by id. False when one of them is gone or still recording. */
    suspend fun mergeIds(firstId: Long, secondId: Long): Boolean {
        val a = journey(firstId) ?: return false
        val b = journey(secondId) ?: return false
        if (a.isOpen || b.isOpen) return false
        merge(listOf(a, b))
        return true
    }

    /** Joins [journeyId] to the journey that [segmentId] is in by now. Returns that one, or null when nothing was joined. */
    suspend fun joinTo(segmentId: Long, journeyId: Long): Long? {
        val earlier = dao.journeyOf(segmentId) ?: return null
        return earlier.takeIf { it != journeyId && mergeIds(it, journeyId) }
    }

    /** The earliest journey of the selection survives; the others are folded into it. */
    suspend fun merge(items: List<JourneyItem>) {
        if (items.size < 2) return
        val sorted = items.sortedBy { it.startMs }
        dao.mergeInto(sorted.first().id, sorted.drop(1).map { it.id })
    }

    /**
     * Undoes one merge: [segmentIds] (the drives of the later trip) become a trip again. Earlier
     * merges inside [journeyId] stay. Returns the id of the trip split off, or null if it is not there any more.
     */
    suspend fun splitOff(journeyId: Long, segmentIds: Set<Long>): Long? {
        val now = dao.segmentsOf(journeyId).map { it.id }.toSet()
        if (segmentIds.isEmpty() || !now.containsAll(segmentIds) || now == segmentIds) return null
        return dao.splitOff(segmentIds.toList(), System.currentTimeMillis())
    }

    suspend fun unmerge(journeyId: Long) = dao.unmerge(journeyId, System.currentTimeMillis())

    suspend fun delete(journeyId: Long) = dao.deleteJourney(journeyId)
}
