// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.data

import android.content.Context
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.JourneyBrief
import io.github.afropsycho.bydtriptracker.core.Merge
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.core.Timeline
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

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

class Repository(context: Context) {
    private val dao = AppDatabase.get(context).tripDao()

    /** Newest first. Journeys without segments (should not exist) are left out. */
    val journeys: Flow<List<JourneyItem>> =
        combine(dao.observeJourneys(), dao.observeSegments()) { js, segs ->
            val byJourney = segs.groupBy { it.journeyId }
            js.mapNotNull { j -> byJourney[j.id]?.let { JourneyItem(j.id, it.sortedBy { s -> s.startMs }) } }
                .sortedByDescending { it.startMs }
        }

    suspend fun journey(id: Long): JourneyItem? =
        dao.segmentsOf(id).takeIf { it.isNotEmpty() }?.let { JourneyItem(id, it) }

    /** Reads all samples of a journey and lays them out for the timeline. Call off the main thread. */
    suspend fun loadTimeline(journeyId: Long): Timeline =
        Timeline(dao.segmentsOf(journeyId).map { s -> dao.samplesOf(s.id).map { it.toFix() } })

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

    /** Merges two finished journeys by id. Does nothing when one of them is gone or still recording. */
    suspend fun mergeIds(firstId: Long, secondId: Long) {
        val a = journey(firstId) ?: return
        val b = journey(secondId) ?: return
        if (!a.isOpen && !b.isOpen) merge(listOf(a, b))
    }

    /** The earliest journey of the selection survives; the others are folded into it. */
    suspend fun merge(items: List<JourneyItem>) {
        if (items.size < 2) return
        val sorted = items.sortedBy { it.startMs }
        dao.mergeInto(sorted.first().id, sorted.drop(1).map { it.id })
    }

    suspend fun unmerge(journeyId: Long) = dao.unmerge(journeyId, System.currentTimeMillis())

    suspend fun delete(journeyId: Long) = dao.deleteJourney(journeyId)
}
