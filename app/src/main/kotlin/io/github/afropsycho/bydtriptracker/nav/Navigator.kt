// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.Geo
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.Origin
import io.github.afropsycho.bydtriptracker.core.nav.Phrases
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.Progress
import io.github.afropsycho.bydtriptracker.core.nav.RouteLine
import io.github.afropsycho.bydtriptracker.core.nav.RouteTracker
import io.github.afropsycho.bydtriptracker.core.nav.Spoken
import io.github.afropsycho.bydtriptracker.core.nav.Stops
import io.github.afropsycho.bydtriptracker.core.nav.VoicePlan
import io.github.afropsycho.bydtriptracker.maps.RouteKeeper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/** What any screen needs to show guidance: the map screen now, the instrument cluster later. */
data class NavState(
    /** What is still ahead: the stops on the way and the destination last. Empty when there is no guidance. */
    val stops: List<Place> = emptyList(),
    /** How many stops were reached or skipped before. */
    val stopsDone: Int = 0,
    val route: NavRoute? = null,
    val progress: Progress? = null,
    /** What was driven of the routes before this one. */
    val driven: List<RouteLine> = emptyList(),
    /** Where the car really is, on the route or not. */
    val fix: Fix? = null,
    /** The first route is being looked for. */
    val calculating: Boolean = false,
    /** The car left the route and a new one is being looked for. */
    val rerouting: Boolean = false,
    val problem: NavProblem? = null,
    /** The route knows the traffic. */
    val traffic: Boolean = false,
    /** Guidance has just ended at this place. */
    val arrivedAt: Place? = null,
) {
    /** Null when there is no guidance. */
    val destination: Place? get() = stops.lastOrNull()
}

/** A position from GPS. */
data class Fix(val lat: Double, val lon: Double, val headingDeg: Double?)

/**
 * Guidance to a destination, with stops on the way or without. It is fed by the recording service, so
 * it goes on while another app is on screen, and it has no part in recording. Everything here runs on the main thread.
 */
object Navigator {
    private val _state = MutableStateFlow(NavState())
    val state: StateFlow<NavState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var app: Context? = null
    private var services: MapServices? = null
    private var voice: Voice? = null
    private var phrases = Phrases(true)
    private var tracker: RouteTracker? = null
    private var plan: VoicePlan? = null
    private var job: Job? = null

    private var lastFix: Location? = null
    private var lastFixMs = 0L
    private var lastTickMs = 0L
    private var lastRequestMs = 0L
    private var failures = 0
    private var saidRerouting = false

    /** When the car was last found to have left the route, 0 when it is on it, and the requests since. */
    private var leftMs = 0L
    private var noticedMs = 0L
    private var requests = 0

    /** Stops of the route in use that were taken off the list already. */
    private var seenStops = 0
    private var savedMs = 0L

    /** [stops] in driving order, the destination last. [done]: how many were reached before, when carrying on. */
    fun start(context: Context, stops: List<Place>, done: Int = 0) {
        if (stops.isEmpty()) return
        val c = context.applicationContext
        end()
        app = c
        val map = MapServices(c)
        services = map
        RecentPlaces(c).add(stops)
        val locale = LocaleHelper.resolve(Prefs(c).language)
        phrases = Phrases(locale.language == "tr")
        voice = Voice(c, if (locale.language == "tr") locale else Locale.US)
        failures = 0
        leftMs = 0
        val from = origin()
        if (from == null) {
            _state.value = NavState(stops, done, problem = NavProblem.NO_POSITION)
            remember()
            return
        }
        _state.value = NavState(stops, done, calculating = true)
        remember()
        request(map, from)
    }

    /** Other stops for the guidance that is running. The route is asked for anew. */
    fun change(stops: List<Place>, done: Int = _state.value.stopsDone) {
        val s = _state.value
        val map = services
        if (s.stops.isEmpty() || map == null) return
        if (stops.isEmpty()) {
            stop()
            return
        }
        job?.cancel()
        job = null
        tracker = null
        plan = null
        failures = 0
        leftMs = 0
        _state.value = NavState(stops, done, driven = drivenSoFar(s), fix = s.fix, calculating = true)
        remember()
        originAhead()?.let { request(map, it) }
    }

    fun skipStop() {
        val s = _state.value
        if (s.stops.size > 1) change(s.stops.drop(1), s.stopsDone + 1)
    }

    /** Guidance that was cut off when the head unit lost power, not longer ago than half a day. */
    fun interrupted(context: Context): Pair<List<Place>, Int>? {
        if (_state.value.stops.isNotEmpty()) return null
        val sp = memory(context)
        // The clock may be a little behind after a start without internet.
        if (Math.abs(System.currentTimeMillis() - sp.getLong("at", 0)) > CARRY_ON_MS) return null
        val stops = Stops.fromJson(sp.getString("stops", null))
        return if (stops.isEmpty()) null else stops to sp.getInt("done", 0)
    }

    fun forgetInterrupted(context: Context) = memory(context).edit().clear().apply()

    private fun memory(context: Context) = context.applicationContext.getSharedPreferences("guidance", Context.MODE_PRIVATE)

    /** Keeps the stops ahead, to carry on with after the head unit was off. */
    private fun remember() {
        val c = app ?: return
        val s = _state.value
        savedMs = SystemClock.elapsedRealtime()
        if (s.stops.isEmpty()) {
            forgetInterrupted(c)
        } else {
            memory(c).edit().putString("stops", Stops.toJson(s.stops)).putInt("done", s.stopsDone).putLong("at", System.currentTimeMillis()).apply()
        }
    }

    fun retry() {
        val s = _state.value
        app?.let { start(it, s.stops, s.stopsDone) }
    }

    /** Ends guidance: the route and the arrows go away. */
    fun stop() {
        end()
        _state.value = NavState()
        remember()
        app?.let { RouteKeeper.end(it) }
    }

    private fun end() {
        job?.cancel()
        job = null
        tracker = null
        plan = null
        saidRerouting = false
        voice?.close()
        voice = null
    }

    fun setMuted(context: Context, muted: Boolean) {
        Prefs(context).navMuted = muted
        if (muted) voice?.silence()
    }

    /** The last known position of the car, or null. */
    fun position(): Origin? = origin()

    /** Where the car is; its direction only while it moves, because standing still it is random. */
    private fun origin(): Origin? {
        val f = lastFix ?: return null
        return Origin(f.latitude, f.longitude, heading(f))
    }

    private fun heading(f: Location): Double? = if (f.hasBearing() && f.speed * 3.6 >= 10) f.bearing.toDouble() else null

    /** A little ahead of the car, where it will be when the answer comes. */
    private fun originAhead(): Origin? {
        val f = lastFix ?: return null
        val heading = heading(f) ?: return origin()
        val ahead = (f.speed * AHEAD_S).coerceIn(10.0, MAX_AHEAD_M)
        val rad = Math.toRadians(heading)
        val lat = f.latitude + ahead * Math.cos(rad) / M_PER_DEG
        val lon = f.longitude + ahead * Math.sin(rad) / (M_PER_DEG * Math.cos(Math.toRadians(f.latitude)))
        return Origin(lat, lon, heading)
    }

    /** [refresh]: only to follow the traffic. The route in use stays when no better one comes. */
    private fun request(map: MapServices, from: Origin, refresh: Boolean = false) {
        val stops = _state.value.stops
        if (stops.isEmpty()) return
        val rerouting = leftMs > 0
        if (rerouting) requests++
        job = scope.launch {
            val a = map.route(from, stops, hurry = rerouting)
            lastRequestMs = SystemClock.elapsedRealtime()
            if (refresh && !a.tomTom) return@launch
            val route = a.value
            val old = _state.value
            // A stop was reached while the answer was on its way: this route would lead back to it.
            if (old.stops != stops) return@launch
            if (route == null) {
                failures++
                // An old route is still better than none: it stays, and the next try comes by itself.
                _state.value = old.copy(calculating = false, problem = a.problem)
                return@launch
            }
            failures = 0
            val next = RouteTracker(route, slackM = MAX_AHEAD_M)
            val f = lastFix
            if (rerouting && requests < MAX_REQUESTS && f != null) {
                val accuracy = if (f.hasAccuracy()) f.accuracy.toDouble() else 10.0
                // The car has turned off again meanwhile: this route is out of date before it was shown.
                if (!next.fits(f.latitude, f.longitude, accuracy, f.speed * 3.6, heading(f))) return@launch
            }
            if (rerouting) {
                app?.let {
                    RerouteLog(it).add(
                        RerouteLog.Entry(System.currentTimeMillis(), noticedMs, SystemClock.elapsedRealtime() - leftMs, requests, a.tomTom),
                    )
                }
            }
            leftMs = 0
            saidRerouting = false
            tracker = next
            seenStops = 0
            plan = VoicePlan(phrases)
            _state.value = NavState(
                stops, old.stopsDone, route = route, problem = a.problem, traffic = a.tomTom, driven = drivenSoFar(old), fix = old.fix,
            )
            if (f != null) follow(f)
            app?.let { RouteKeeper.begin(it, route, stops) }
        }
    }

    private fun drivenSoFar(s: NavState): List<RouteLine> {
        val r = s.route ?: return s.driven
        val along = s.progress?.alongM ?: 0.0
        return if (along < 1) s.driven else s.driven + r.part(0.0, along)
    }

    fun onLocation(l: Location) {
        val gps = l.provider == LocationManager.GPS_PROVIDER
        val now = SystemClock.elapsedRealtime()
        // Positions from the network are too rough to guide by, but good enough to plan from.
        if (!gps && lastFix?.provider == LocationManager.GPS_PROVIDER) return
        lastFix = l
        if (!gps || l.hasAccuracy() && l.accuracy > MAX_ACCURACY_M) return
        lastFixMs = now
        follow(l)
    }

    private fun follow(l: Location) {
        val t = tracker ?: return
        val kmh = l.speed * 3.6
        show(t.onPosition(SystemClock.elapsedRealtime(), l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy.toDouble() else 10.0, kmh, heading(l)), kmh, l)
    }

    /** Called twice a second. [carKmh] is null when the car does not tell its speed. */
    fun tick(carKmh: Double?, gear: String?) {
        val now = SystemClock.elapsedRealtime()
        val passed = (now - lastTickMs).coerceIn(0, 2_000)
        lastTickMs = now
        val s = _state.value
        val nextStop = s.stops.firstOrNull() ?: return
        val t = tracker
        if (now - savedMs > SAVE_MS) remember()

        val silent = now - lastFixMs
        if (t != null && lastFixMs > 0 && silent > FIX_LATE_MS) {
            // A tunnel. The car's own speed carries the guidance on; the last GPS speed only for a while.
            val kmh = carKmh ?: if (silent < GUESS_MS) (lastFix?.speed ?: 0f) * 3.6 else 0.0
            show(t.advance(kmh / 3.6 * passed / 1000.0), kmh, null)
        }

        // Parked close by, where the road does not go any further.
        val f = lastFix
        val driven = _state.value.progress?.alongM ?: 0.0
        if (t != null && gear == "P" && driven > 50 && f != null && Geo.distanceM(f.latitude, f.longitude, nextStop.lat, nextStop.lon) < PARKED_M) {
            if (_state.value.stops.firstOrNull() != nextStop) return
            if (_state.value.stops.size == 1) {
                arrive(nextStop)
            } else {
                reached(1)
                change(_state.value.stops)
            }
            return
        }
        if (job?.isActive == true) return
        val map = services ?: return
        val since = now - lastRequestMs
        val state = _state.value
        val p = state.progress
        // At once the first time, two seconds after a failure, then ever slower.
        val wait = if (failures == 0) 0L else RETRY_MS shl (failures - 1).coerceAtMost(4)
        when {
            t == null -> if (state.problem != NavProblem.NO_ROUTE && since > wait) {
                val from = origin() ?: return
                _state.value = state.copy(calculating = true)
                request(map, from)
            }
            p != null && p.offRoute -> if (since >= wait && silent < FIX_LATE_MS) request(map, originAhead() ?: return)
            p != null && state.traffic && since > TRAFFIC_MS && p.remainingS > 600 && p.nextInM > 2_000 && silent < FIX_LATE_MS ->
                request(map, originAhead() ?: return, refresh = true)
        }
    }

    /** [at] is null in a tunnel, where the place on the route is all there is. */
    private fun show(p: Progress, kmh: Double, at: Location?) {
        if (p.stopsDone > seenStops) {
            reached(p.stopsDone - seenStops)
            seenStops = p.stopsDone
        }
        val s = _state.value
        val to = s.destination ?: return
        if (p.arrived) {
            arrive(to)
            return
        }
        // Back on the route: a failed search for a new one no longer matters.
        val problem = s.problem?.takeIf { p.offRoute || it == NavProblem.BAD_KEY || it == NavProblem.LIMIT }
        val fix = at?.let { Fix(it.latitude, it.longitude, heading(it)) } ?: if (p.onLine) null else s.fix
        _state.value = s.copy(progress = p, rerouting = p.offRoute, problem = problem, fix = fix)
        if (p.offRoute) {
            if (leftMs == 0L) {
                leftMs = SystemClock.elapsedRealtime()
                noticedMs = p.noticedAfterMs
                requests = 0
                failures = 0
            }
            if (!saidRerouting) say(Spoken(listOf(phrases.rerouting)))
            saidRerouting = true
            // Without waiting for the next tick.
            val map = services
            if (job?.isActive != true && failures == 0 && map != null) originAhead()?.let { request(map, it) }
        } else {
            saidRerouting = false
            leftMs = 0
            val plan = plan ?: return
            plan.next(p, kmh)?.let { say(it) }
            plan.upcoming(p, kmh)?.let {
                if (it != prepared && app?.let { c -> Prefs(c).navMuted } != true) {
                    prepared = it
                    voice?.prepare(it)
                }
            }
        }
    }

    /** The next [count] stops are done; a new route must never lead back to them. */
    private fun reached(count: Int) {
        val s = _state.value
        val done = s.stopsDone + count
        _state.value = s.copy(stops = s.stops.drop(count.coerceAtMost(s.stops.size - 1)), stopsDone = done)
        remember()
        say(Spoken(listOf(phrases.stopReached(done))))
    }

    private fun arrive(to: Place) {
        job?.cancel()
        job = null
        tracker = null
        plan = null
        say(Spoken(listOf(phrases.arrived)))
        _state.value = NavState(arrivedAt = to)
        remember()
        app?.let { RouteKeeper.end(it) }
    }

    private var prepared: Spoken? = null

    private fun say(text: Spoken) {
        val c = app ?: return
        if (!Prefs(c).navMuted) voice?.say(text)
    }

    private const val MAX_ACCURACY_M = 60f
    private const val FIX_LATE_MS = 2_500L
    private const val GUESS_MS = 60_000L
    private const val SAVE_MS = 60_000L
    private const val CARRY_ON_MS = 12 * 3_600_000L
    private const val PARKED_M = 150.0
    private const val RETRY_MS = 2_000L
    private const val AHEAD_S = 2.0
    private const val MAX_AHEAD_M = 60.0
    private const val M_PER_DEG = 111_195.0

    /** After this many answers that no longer fitted, the next one is shown as it is. */
    private const val MAX_REQUESTS = 4

    /** Not more often than every five minutes, as agreed for the free amount; ten is enough. */
    private const val TRAFFIC_MS = 600_000L
}
