// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

object Near {
    /** Whether two addresses share their first [prefix] bits, which makes them members of the same network. */
    fun same(a: ByteArray, b: ByteArray, prefix: Int): Boolean {
        if (a.size != b.size || prefix <= 0 || prefix > a.size * 8) return false
        for (i in 0 until prefix) {
            val bit = 0x80 ushr (i % 8)
            if ((a[i / 8].toInt() and bit) != (b[i / 8].toInt() and bit)) return false
        }
        return true
    }
}
