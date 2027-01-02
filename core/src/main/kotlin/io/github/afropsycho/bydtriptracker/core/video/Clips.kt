// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

import io.github.afropsycho.bydtriptracker.core.Timeline

/**
 * One video file, described by its name alone, so that a list of files is all there is to keep and a
 * sudden loss of power cannot leave the two apart. Times are on the clock that runs since the head unit
 * was started ([boot] says which start), which never jumps.
 */
data class Clip(
    val boot: Int,
    val startUp: Long,
    val endUp: Long,
    /** The ordinary clock at the start, for showing. It can be wrong after a start without internet. */
    val startMs: Long,
    val kind: Kind,
    val reason: Reason,
) {
    enum class Kind(val letter: Char) {
        /** Part of a drive; the oldest goes when the room is used up. */
        DRIVE('d'),

        /** A drive the person wants to keep. */
        KEPT('k'),

        /** Around something that happened. */
        FLAGGED('f'),
    }

    /** [SHOCK] is felt while driving, [KNOCK] while sentry watches. */
    enum class Reason { NONE, BUTTON, BRAKE, SHOCK, MOTION, KNOCK }

    val durationMs: Long get() = endUp - startUp

    /** From sentry, and not from a drive. */
    val sentry: Boolean get() = reason == Reason.MOTION || reason == Reason.KNOCK

    /** Goes when the room is used up: drives, and mere motion around the parked car. */
    val passing: Boolean get() = kind == Kind.DRIVE || kind == Kind.FLAGGED && reason == Reason.MOTION

    /** What becomes of it when the person wants to keep it, or no longer does; null when nothing changes. */
    fun kept(keep: Boolean): Clip? = when {
        keep && passing -> copy(kind = Kind.KEPT)
        !keep && kind == Kind.KEPT -> copy(kind = if (sentry) Kind.FLAGGED else Kind.DRIVE)
        else -> null
    }

    /** The moment that stands for the whole: of a flagged clip when it was flagged, which is 15 s after its start unless the engine had only just begun. */
    val coverMs: Long
        get() = if (kind == Kind.FLAGGED || sentry) minOf(BEFORE_MS, durationMs - AFTER_MS).coerceAtLeast(0) else minOf(3_000, durationMs / 2)

    val name: String get() = "v_${boot}_${startUp}_${endUp}_${startMs}_${kind.letter}_${reason.name.lowercase()}.mp4"

    companion object {
        /** A flagged clip begins this long before what happened, and ends this long after it at the earliest. */
        const val BEFORE_MS = 15_000L
        const val AFTER_MS = 15_000L

        private val form = Regex("v_(\\d{1,9})_(\\d{1,15})_(\\d{1,15})_(\\d{1,15})_([dkf])_([a-z]{1,10})\\.mp4")

        fun parse(name: String): Clip? {
            val g = form.matchEntire(name)?.groupValues ?: return null
            return Clip(
                g[1].toInt(), g[2].toLong(), g[3].toLong(), g[4].toLong(),
                Kind.values().first { it.letter == g[5][0] },
                Reason.values().firstOrNull { it.name.equals(g[6], ignoreCase = true) } ?: Reason.NONE,
            )
        }
    }
}

object VideoQuota {
    /** The files to delete, oldest first, so that the passing ones take no more than [limit]. The others do not count. */
    fun toDelete(files: List<Pair<Clip, Long>>, limit: Long): List<Clip> {
        val drives = files.filter { it.first.passing }.sortedWith(compareBy({ it.first.startMs }, { it.first.boot }, { it.first.startUp }))
        var used = drives.sumOf { it.second }
        val out = ArrayList<Clip>()
        for ((c, size) in drives) {
            if (used <= limit) break
            out.add(c)
            used -= size
        }
        return out
    }
}

/** Slices that follow each other, shown as one video of at most half an hour. */
class VideoGroup(val clips: List<Clip>) {
    val startMs: Long get() = clips.first().startMs
    val durationMs: Long get() = clips.sumOf { it.durationMs }

    companion object {
        const val MOST_MS = 30 * 60_000L
        private const val HOLE_MS = 5_000L

        /** Newest first. Flagged clips stand on their own. */
        fun of(clips: List<Clip>): List<VideoGroup> {
            val out = ArrayList<VideoGroup>()
            var cur = ArrayList<Clip>()
            fun done() {
                if (cur.isNotEmpty()) out.add(VideoGroup(cur))
                cur = ArrayList()
            }
            val alone = { c: Clip -> c.kind == Clip.Kind.FLAGGED || c.sentry }
            for (c in clips.filterNot(alone).sortedWith(compareBy({ it.boot }, { it.startUp }))) {
                val last = cur.lastOrNull()
                if (last != null && (c.boot != last.boot || c.startUp - last.endUp > HOLE_MS || c.endUp - cur.first().startUp > MOST_MS || c.kind != last.kind)) done()
                cur.add(c)
            }
            done()
            clips.filter(alone).forEach { out.add(VideoGroup(listOf(it))) }
            return out.sortedByDescending { it.startMs }
        }
    }
}

/** Which video belongs to which moment of a trip. */
class VideoSync(private val t: Timeline, clips: List<Clip>) {
    /** Where to look: [offsetMs] into [clip]. */
    class Spot(val clip: Clip, val offsetMs: Long)

    private val clips: List<Clip>

    /** Stretches of the trip with video, as sample numbers. */
    val covered: List<IntRange>

    init {
        val boots = HashSet<Int>()
        for (i in 0 until t.size) if (t.upMs[i] >= 0) boots.add(t.boot[i])
        // Drives before flagged clips: they run on, while a flagged clip ends after half a minute.
        this.clips = clips.filter { it.boot in boots }.sortedWith(compareBy({ it.kind == Clip.Kind.FLAGGED || it.sentry }, { it.startUp }))
        val out = ArrayList<IntRange>()
        var from = -1
        for (i in 0 until t.size) {
            val has = at(t.boot[i], t.upMs[i]) != null
            val cut = i > 0 && t.breakAfter(i - 1) != null
            if (from >= 0 && (!has || cut)) {
                out.add(from until i)
                from = -1
            }
            if (has && from < 0) from = i
        }
        if (from >= 0) out.add(from until t.size)
        covered = out.filter { it.last > it.first }
    }

    val isEmpty: Boolean get() = covered.isEmpty()

    /** The files that show this trip. */
    val used: List<Clip> = this.clips.filter { c -> (0 until t.size).any { t.boot[it] == c.boot && t.upMs[it] in c.startUp..c.endUp } }

    private fun at(boot: Int, up: Long): Spot? {
        if (up < 0) return null
        val c = clips.firstOrNull { it.boot == boot && up >= it.startUp && up < it.endUp } ?: return null
        return Spot(c, up - c.startUp)
    }

    /** The video at a moment of the drive axis, or null where nothing was recorded. */
    fun at(axisMs: Double): Spot? {
        if (t.size == 0) return null
        val i = t.indexAtAxis(axisMs.toLong())
        if (t.upMs[i] < 0) return null
        // Between two samples time runs evenly.
        return at(t.boot[i], t.upMs[i] + (axisMs - t.axisMs[i]).toLong())
    }

    companion object {
        private const val HOLE_MS = 10_000L

        /** The other way round: the moment of the trip that [clip] shows at [offsetMs], or null when the trip was not recorded then. */
        fun axisOf(t: Timeline, clip: Clip, offsetMs: Long): Double? {
            val up = clip.startUp + offsetMs
            var i = -1
            for (k in 0 until t.size) if (t.boot[k] == clip.boot && t.upMs[k] in 0..up && (i < 0 || t.upMs[k] >= t.upMs[i])) i = k
            if (i < 0) return null
            val next = if (i + 1 < t.size && t.breakAfter(i) == null) t.axisMs[i + 1] else t.axisMs[i]
            return if (up - t.upMs[i] > HOLE_MS) null else minOf(t.axisMs[i] + up - t.upMs[i], next).toDouble()
        }
    }
}
