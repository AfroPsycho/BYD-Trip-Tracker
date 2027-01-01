// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

/**
 * A JSON value from a map service. Reading something that is not there gives an empty value instead
 * of an error, because answers differ from place to place and optional parts are often missing.
 */
class Json private constructor(private val v: Any?) {

    val exists: Boolean get() = v != null

    operator fun get(key: String): Json = Json((v as? Map<*, *>)?.get(key))
    operator fun get(index: Int): Json = Json((v as? List<*>)?.getOrNull(index))

    val list: List<Json> get() = (v as? List<*>)?.map { Json(it) } ?: emptyList()

    /** The names inside an object. */
    val keys: List<String> get() = (v as? Map<*, *>)?.keys?.mapNotNull { it as? String } ?: emptyList()
    val number: Double? get() = v as? Double
    val int: Int? get() = number?.toInt()
    val isTrue: Boolean get() = v == true

    /** The text, or empty when it is missing. */
    val text: String
        get() = when (v) {
            is String -> v
            is Double -> if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
            else -> ""
        }

    companion object {
        /** Throws [IllegalArgumentException] when [s] is not JSON. */
        fun parse(s: String): Json {
            val p = Parser(s)
            val v = p.value()
            p.end()
            return Json(v)
        }

        /** [s] as a JSON string, with its quotes. */
        fun quote(s: String): String {
            val sb = StringBuilder("\"")
            for (c in s) {
                when {
                    c == '"' || c == '\\' -> sb.append('\\').append(c)
                    c < ' ' -> sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    else -> sb.append(c)
                }
            }
            return sb.append('"').toString()
        }
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun end() {
            space()
            if (i != s.length) fail()
        }

        private fun fail(): Nothing = throw IllegalArgumentException("not JSON at $i")

        private fun space() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun peek(): Char {
            space()
            return if (i < s.length) s[i] else fail()
        }

        private fun word(w: String, value: Any?): Any? {
            if (!s.startsWith(w, i)) fail()
            i += w.length
            return value
        }

        fun value(): Any? = when (peek()) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> num()
        }

        private fun num(): Double {
            val from = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(from, i).toDoubleOrNull() ?: fail()
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            if (peek() == '}') {
                i++
                return m
            }
            while (true) {
                if (peek() != '"') fail()
                val k = str()
                if (peek() != ':') fail()
                i++
                m[k] = value()
                when (peek()) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return m
                    }
                    else -> fail()
                }
            }
        }

        private fun arr(): List<Any?> {
            val a = ArrayList<Any?>()
            i++
            if (peek() == ']') {
                i++
                return a
            }
            while (true) {
                a.add(value())
                when (peek()) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return a
                    }
                    else -> fail()
                }
            }
        }

        private fun str(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail()
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c != '\\') {
                    sb.append(c)
                    continue
                }
                if (i >= s.length) fail()
                when (val e = s[i++]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000c')
                    'u' -> {
                        if (i + 4 > s.length) fail()
                        sb.append((s.substring(i, i + 4).toIntOrNull(16) ?: fail()).toChar())
                        i += 4
                    }
                    else -> sb.append(e)
                }
            }
        }
    }
}
