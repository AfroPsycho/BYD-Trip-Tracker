// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** GPS altitude is noisy. These helpers smooth it and count climbing and descending. */
object Altitude {

    /**
     * Fills gaps (NaN), applies a median filter of 5 and then a centred moving average of 7.
     * Returns an array of the same size; all NaN when there is no altitude at all.
     */
    fun smooth(raw: DoubleArray): DoubleArray {
        val n = raw.size
        if (n == 0) return DoubleArray(0)
        val firstValid = raw.indexOfFirst { !it.isNaN() }
        if (firstValid < 0) return DoubleArray(n) { Double.NaN }

        val filled = DoubleArray(n)
        var last = raw[firstValid]
        for (i in 0 until n) {
            if (!raw[i].isNaN()) last = raw[i]
            filled[i] = last
        }

        val median = DoubleArray(n)
        for (i in 0 until n) {
            val from = maxOf(0, i - 2)
            val to = minOf(n - 1, i + 2)
            val w = filled.copyOfRange(from, to + 1)
            w.sort()
            median[i] = w[w.size / 2]
        }

        val out = DoubleArray(n)
        for (i in 0 until n) {
            val from = maxOf(0, i - 3)
            val to = minOf(n - 1, i + 3)
            var sum = 0.0
            for (k in from..to) sum += median[k]
            out[i] = sum / (to - from + 1)
        }
        return out
    }

    /**
     * Cumulative ascent and descent in metres at every index. A change only counts once it
     * exceeds [thresholdM] from the last counted level, so small wobble adds nothing.
     */
    fun cumulativeGainLoss(alt: DoubleArray, thresholdM: Double = 3.0): Pair<DoubleArray, DoubleArray> {
        val n = alt.size
        val asc = DoubleArray(n)
        val desc = DoubleArray(n)
        if (n == 0) return asc to desc
        var ref = Double.NaN
        var a = 0.0
        var d = 0.0
        for (i in 0 until n) {
            val v = alt[i]
            if (!v.isNaN()) {
                if (ref.isNaN()) {
                    ref = v
                } else {
                    val diff = v - ref
                    if (diff >= thresholdM) {
                        a += diff
                        ref = v
                    } else if (diff <= -thresholdM) {
                        d += -diff
                        ref = v
                    }
                }
            }
            asc[i] = a
            desc[i] = d
        }
        return asc to desc
    }
}
