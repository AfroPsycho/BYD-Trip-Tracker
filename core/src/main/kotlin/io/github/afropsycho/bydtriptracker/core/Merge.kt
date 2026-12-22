// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** The few facts about a journey that are needed to decide whether two of them belong together. */
data class JourneyBrief(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
)

data class MergeSuggestion(
    val firstId: Long,
    val secondId: Long,
    val gapMs: Long,
    val distanceM: Double,
)

enum class MergeWarning {
    /** More than 24 hours between the two. */
    GAP_OVER_24H,

    /** The second one starts more than 2 km from where the first one ended (ferry, tow truck, missing data). */
    FAR_APART,

    /** The two overlap in time. */
    OVERLAP,
}

object Merge {
    const val DEFAULT_MAX_GAP_MS = 4 * 3_600_000L
    const val DEFAULT_MAX_DISTANCE_M = 300.0
    const val WARN_GAP_MS = 24 * 3_600_000L
    const val WARN_DISTANCE_M = 2_000.0

    /**
     * Pairs of journeys that follow each other closely in time and place: the second starts
     * soon after the first ended, close to where it ended. Only neighbours are suggested.
     */
    fun suggest(
        journeys: List<JourneyBrief>,
        maxGapMs: Long = DEFAULT_MAX_GAP_MS,
        maxDistanceM: Double = DEFAULT_MAX_DISTANCE_M,
    ): List<MergeSuggestion> {
        val sorted = journeys.sortedBy { it.startMs }
        val out = ArrayList<MergeSuggestion>()
        for (k in 0 until sorted.size - 1) {
            val a = sorted[k]
            val b = sorted[k + 1]
            val gap = b.startMs - a.endMs
            if (gap < 0 || gap > maxGapMs) continue
            val d = Geo.distanceM(a.endLat, a.endLon, b.startLat, b.startLon)
            if (d <= maxDistanceM) out.add(MergeSuggestion(a.id, b.id, gap, d))
        }
        return out
    }

    /** Things the person should be told about before merging [later] after [earlier]. */
    fun warnings(earlier: JourneyBrief, later: JourneyBrief): List<MergeWarning> {
        val out = ArrayList<MergeWarning>()
        val gap = later.startMs - earlier.endMs
        if (gap < 0) out.add(MergeWarning.OVERLAP)
        if (gap > WARN_GAP_MS) out.add(MergeWarning.GAP_OVER_24H)
        if (Geo.distanceM(earlier.endLat, earlier.endLon, later.startLat, later.startLon) > WARN_DISTANCE_M) {
            out.add(MergeWarning.FAR_APART)
        }
        return out
    }

    /** Warnings for a whole selection, checked pair by pair in time order. Each kind is reported once. */
    fun warningsFor(selection: List<JourneyBrief>): Set<MergeWarning> {
        val sorted = selection.sortedBy { it.startMs }
        val out = LinkedHashSet<MergeWarning>()
        for (k in 0 until sorted.size - 1) out.addAll(warnings(sorted[k], sorted[k + 1]))
        return out
    }
}
