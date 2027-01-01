// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.nav.LinkStops
import io.github.afropsycho.bydtriptracker.core.nav.MapsLink
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.OpenServices
import io.github.afropsycho.bydtriptracker.core.nav.Origin
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.ServiceRequest
import io.github.afropsycho.bydtriptracker.core.nav.Suggestion
import io.github.afropsycho.bydtriptracker.core.nav.TomTom
import io.github.afropsycho.bydtriptracker.offline.OfflineRouter
import io.github.afropsycho.bydtriptracker.offline.OfflineSearch
import io.github.afropsycho.bydtriptracker.ui.isOnline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.UUID

/** Why a request did not work, or did not work the way it was meant to. */
enum class NavProblem { OFFLINE, BAD_KEY, LIMIT, SERVICE, NO_ROUTE, NO_POSITION }

/** What came back. With a [value] and a [problem], another service had to help out. */
class Answer<T>(val value: T?, val problem: NavProblem?, val tomTom: Boolean = false, val offline: Boolean = false)

/** TomTom's free monthly amounts, per kind of request. */
enum class Quota(val free: Int) { ROUTE(20_000), SUGGEST(10_000), DETAILS(5_000), GEOCODE(20_000) }

/** Counts the requests of this month, so that the free amounts are never used up by surprise. */
class UsageCounter(context: Context) {
    private val sp = (context.applicationContext ?: context).getSharedPreferences("usage", Context.MODE_PRIVATE)

    fun used(q: Quota): Int = if (sp.getString("month", "") == month()) sp.getInt(q.name, 0) else 0

    fun allowed(q: Quota): Boolean = used(q) < q.free * 9 / 10

    @Synchronized
    fun add(q: Quota) {
        val now = month()
        val e = sp.edit()
        if (sp.getString("month", "") != now) e.clear().putString("month", now)
        e.putInt(q.name, used(q) + 1).apply()
    }

    private fun month(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}"
    }
}

/**
 * Finds places and routes. TomTom answers when the person has entered a key; without one, or when
 * TomTom fails or its free amount is nearly used, the open services do.
 */
class MapServices(private val context: Context) {
    private val prefs = Prefs(context)
    private val usage = UsageCounter(context)
    private var session = UUID.randomUUID().toString()

    private val lang: String get() = LocaleHelper.resolve(prefs.language).toLanguageTag()

    /** Whether results may be asked for while the person is still typing. */
    val searchesWhileTyping: Boolean
        get() = if (isOnline(context)) prefs.tomTomKey.isNotEmpty() && usage.allowed(Quota.SUGGEST) else OfflineSearch.isReady(context)

    /** Suggestions while typing: TomTom, or the places on the device; the open service is not meant for that. */
    suspend fun suggest(query: String, lat: Double?, lon: Double?): Answer<List<Suggestion>> =
        if (!isOnline(context)) onDevice(query, lat, lon) ?: Answer(null, NavProblem.OFFLINE) else fromTomTom(query, lat, lon)

    private suspend fun fromTomTom(query: String, lat: Double?, lon: Double?): Answer<List<Suggestion>> =
        tomTom(Quota.SUGGEST, { TomTom.suggest(it, query, lat, lon, session, lang) }) { TomTom.parseSuggest(it) }

    /** Without an answer from the internet, the places on the device are searched. */
    suspend fun search(query: String, lat: Double?, lon: Double?): Answer<List<Suggestion>> {
        if (!isOnline(context)) return onDevice(query, lat, lon) ?: Answer(null, NavProblem.OFFLINE)
        val a = withFallback(
            { fromTomTom(query, lat, lon) },
            { open(OpenServices.search(query, lat, lon)) { OpenServices.parseSearch(it, lat, lon) } },
        )
        return if (a.value.isNullOrEmpty() && a.problem != null) onDevice(query, lat, lon) ?: a else a
    }

    private suspend fun onDevice(query: String, lat: Double?, lon: Double?): Answer<List<Suggestion>>? {
        if (!OfflineSearch.isReady(context)) return null
        return Answer(withContext(Dispatchers.IO) { OfflineSearch.find(context, query, lat, lon) }, null, offline = true)
    }

    /** The places of a Google Maps link, with those that have only a name looked up. Null value and no problem: the link holds none. */
    suspend fun openLink(url: String, lat: Double?, lon: Double?): Answer<Pair<List<Place>, Boolean>> {
        var lost = false
        val found: LinkStops? = withContext(Dispatchers.IO) {
            MapsLink.resolve(url) { u ->
                try {
                    leadsTo(u)
                } catch (_: IOException) {
                    lost = true
                    null
                }
            }
        }
        if (found == null) return Answer(null, if (lost) NavProblem.OFFLINE else null)
        val stops = ArrayList<Place>()
        for (s in found.stops) {
            val la = s.lat
            val lo = s.lon
            if (la != null && lo != null) {
                stops.add(Place(s.name, "", la, lo))
                continue
            }
            val a = search(s.name, lat, lon)
            // With one stop missing the route would be a wrong one.
            stops.add(a.value?.firstOrNull()?.let { locate(it).value } ?: return Answer(null, a.problem))
        }
        return Answer(stops to found.fromStart, null)
    }

    private fun leadsTo(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "BYDTripTracker/${BuildConfig.VERSION_NAME}")
            if (c.responseCode in 300..399) c.getHeaderField("Location") else null
        } finally {
            c.disconnect()
        }
    }

    /** Where a suggestion is. Ends the search session, as the service asks. */
    suspend fun locate(s: Suggestion): Answer<Place> {
        s.place?.let { return Answer(it, null) }
        val a = tomTom(Quota.DETAILS, { TomTom.details(it, s.ref, session, lang) }) { TomTom.parseDetails(it, s) }
        session = UUID.randomUUID().toString()
        return a
    }

    /** The address of a point on the map, or empty. */
    suspend fun addressAt(lat: Double, lon: Double): String = withFallback(
        { tomTom(Quota.GEOCODE, { TomTom.reverse(it, lat, lon, lang) }) { TomTom.parseReverse(it) } },
        { open(OpenServices.reverse(lat, lon)) { OpenServices.parseReverse(it) } },
    ).value ?: ""

    /** [hurry]: the car is driving without a route, so the other service is asked when TomTom takes long. */
    suspend fun route(from: Origin, stops: List<Place>, hurry: Boolean = false): Answer<NavRoute> {
        if (!isOnline(context)) return routeOnDevice(from, stops) ?: Answer(null, NavProblem.OFFLINE)
        if (!hurry || !OfflineRouter.isReady(context)) {
            val a = online(from, stops, hurry)
            return if (a.value == null && a.problem != NavProblem.NO_ROUTE) routeOnDevice(from, stops) ?: a else a
        }
        // A network without internet, as in a tunnel, must not keep the driver waiting.
        val answer = background.async { online(from, stops, true) }
        val a = withTimeoutOrNull(HURRY_MS * 2) { answer.await() }
        return if (a?.value != null) a else routeOnDevice(from, stops) ?: a ?: answer.await()
    }

    private suspend fun routeOnDevice(from: Origin, stops: List<Place>): Answer<NavRoute>? {
        if (!OfflineRouter.isReady(context)) return null
        return withContext(Dispatchers.Default) { OfflineRouter.route(context, from, stops) }?.let { Answer(it, null, offline = true) }
    }

    private suspend fun online(from: Origin, stops: List<Place>, hurry: Boolean): Answer<NavRoute> {
        val a = withFallback(
            {
                val ask: suspend () -> Answer<NavRoute> =
                    { tomTom(Quota.ROUTE, { TomTom.route(it, from, stops) }) { TomTom.parseRoute(it, stops) } }
                if (hurry) {
                    // A blocked connection cannot be interrupted, so it is left behind rather than waited for.
                    val answer = background.async { ask() }
                    withTimeoutOrNull(HURRY_MS) { answer.await() } ?: Answer(null, NavProblem.SERVICE)
                } else {
                    ask()
                }
            },
            { open(OpenServices.route(from, stops)) { OpenServices.parseRoute(it, stops) } },
        )
        return if (a.value == null && a.problem == null) Answer(null, NavProblem.NO_ROUTE) else a
    }

    /** Tries the key with one small search. Null when it works. */
    suspend fun checkKey(): NavProblem? = fromTomTom("Ankara", null, null).problem

    private suspend fun <T> withFallback(first: suspend () -> Answer<T>, second: suspend () -> Answer<T>): Answer<T> {
        if (prefs.tomTomKey.isEmpty()) return second()
        val a = first()
        if (a.value != null || a.problem == NavProblem.OFFLINE) return a
        val b = second()
        // The reason the person's own service did not answer matters more than how the other one did.
        return Answer(b.value, a.problem ?: b.problem)
    }

    private suspend fun <T> tomTom(q: Quota, request: (String) -> ServiceRequest, parse: (String) -> T?): Answer<T> {
        val key = prefs.tomTomKey
        if (key.isEmpty()) return Answer(null, NavProblem.BAD_KEY)
        if (!usage.allowed(q)) return Answer(null, NavProblem.LIMIT)
        usage.add(q)
        return call(request(key), true, parse)
    }

    private suspend fun <T> open(request: ServiceRequest, parse: (String) -> T?): Answer<T> = openLock.withLock {
        val wait = lastOpenMs + OPEN_GAP_MS - SystemClock.elapsedRealtime()
        if (lastOpenMs > 0 && wait > 0) delay(wait)
        lastOpenMs = SystemClock.elapsedRealtime()
        call(request, false, parse)
    }

    private suspend fun <T> call(r: ServiceRequest, tomTom: Boolean, parse: (String) -> T?): Answer<T> =
        withContext(Dispatchers.IO) {
            var c: HttpURLConnection? = null
            try {
                c = URL(r.url).openConnection() as HttpURLConnection
                c.connectTimeout = 8_000
                c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", "BYDTripTracker/${BuildConfig.VERSION_NAME} (+${BuildConfig.REPO_URL})")
                c.setRequestProperty("Accept", "application/json")
                for ((k, v) in r.headers) c.setRequestProperty(k, v)
                val body = r.body
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                when (c.responseCode) {
                    in 200..299 -> Answer(parse(c.inputStream.bufferedReader().use { it.readText() }), null, tomTom)
                    401, 403 -> Answer(null, if (tomTom) NavProblem.BAD_KEY else NavProblem.SERVICE)
                    429 -> Answer(null, NavProblem.LIMIT)
                    // The route services answer 400 when no road leads there.
                    400, 404 -> Answer(null, if (r.url.contains("oute")) NavProblem.NO_ROUTE else NavProblem.SERVICE)
                    else -> Answer(null, NavProblem.SERVICE)
                }
            } catch (_: IOException) {
                Answer(null, NavProblem.OFFLINE)
            } catch (_: IllegalArgumentException) {
                // Not the answer of a map service, for example the sign-in page of a Wi-Fi network.
                Answer(null, NavProblem.SERVICE)
            } finally {
                c?.disconnect()
            }
        }

    private companion object {
        const val OPEN_GAP_MS = 1_100L
        const val HURRY_MS = 3_500L
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val openLock = Mutex()
        var lastOpenMs = 0L
    }
}
