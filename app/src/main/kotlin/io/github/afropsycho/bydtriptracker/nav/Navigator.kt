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
import io.github.afropsycho.bydtriptracker.core.nav.VoicePlan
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
    /** Null when there is no guidance. */
    val destination: Place? = null,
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
)

/** A position from GPS. */
data class Fix(val lat: Double, val lon: Double, val headingDeg: Double?)

/**
 * Guidance to one destination. It is fed by the recording service, so it goes on while another app
 * is on screen, and it has no part in recording. Everything here runs on the main thread.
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

    fun start(context: Context, to: Place) {
        val c = context.applicationContext
        end()
        app = c
        val map = MapServices(c)
        services = map
        SavedPlaces(c).addRecent(to)
        val locale = LocaleHelper.resolve(Prefs(c).language)
        phrases = Phrases(locale.language == "tr")
        voice = Voice(c, if (locale.language == "tr") locale else Locale.US)
        failures = 0
        leftMs = 0
        val from = origin()
        if (from == null) {
            _state.value = NavState(destination = to, problem = NavProblem.NO_POSITION)
            return
        }
        _state.value = NavState(destination = to, calculating = true)
        request(map, from, to)
    }

    fun retry() {
        val to = _state.value.destination ?: return
        app?.let { start(it, to) }
    }

    /** Ends guidance: the route and the arrows go away. */
    fun stop() {
        end()
        _state.value = NavState()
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
    private fun request(map: MapServices, from: Origin, to: Place, refresh: Boolean = false) {
        val rerouting = leftMs > 0
        if (rerouting) requests++
        job = scope.launch {
            val a = map.route(from, to, hurry = rerouting)
            lastRequestMs = SystemClock.elapsedRealtime()
            if (refresh && !a.tomTom) return@launch
            val route = a.value
            val old = _state.value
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
            plan = VoicePlan(phrases)
            _state.value = NavState(
                destination = to, route = route, problem = a.problem, traffic = a.tomTom, driven = drivenSoFar(old), fix = old.fix,
            )
            if (f != null) follow(f)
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
        val to = s.destination ?: return
        val t = tracker

        val silent = now - lastFixMs
        if (t != null && lastFixMs > 0 && silent > FIX_LATE_MS) {
            // A tunnel. The car's own speed carries the guidance on; the last GPS speed only for a while.
            val kmh = carKmh ?: if (silent < GUESS_MS) (lastFix?.speed ?: 0f) * 3.6 else 0.0
            show(t.advance(kmh / 3.6 * passed / 1000.0), kmh, null)
        }

        // Parked close by, where the road does not go any further.
        val f = lastFix
        val driven = _state.value.progress?.alongM ?: 0.0
        if (t != null && gear == "P" && driven > 50 && f != null && Geo.distanceM(f.latitude, f.longitude, to.lat, to.lon) < PARKED_M) {
            arrive(to)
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
                request(map, from, to)
            }
            p != null && p.offRoute -> if (since >= wait && silent < FIX_LATE_MS) request(map, originAhead() ?: return, to)
            p != null && state.traffic && since > TRAFFIC_MS && p.remainingS > 600 && p.nextInM > 2_000 && silent < FIX_LATE_MS ->
                request(map, originAhead() ?: return, to, refresh = true)
        }
    }

    /** [at] is null in a tunnel, where the place on the route is all there is. */
    private fun show(p: Progress, kmh: Double, at: Location?) {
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
            if (job?.isActive != true && failures == 0 && map != null) originAhead()?.let { request(map, it, to) }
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

    private fun arrive(to: Place) {
        job?.cancel()
        job = null
        tracker = null
        plan = null
        say(Spoken(listOf(phrases.arrived)))
        _state.value = NavState(arrivedAt = to)
    }

    private var prepared: Spoken? = null

    private fun say(text: Spoken) {
        val c = app ?: return
        if (!Prefs(c).navMuted) voice?.say(text)
    }

    private const val MAX_ACCURACY_M = 60f
    private const val FIX_LATE_MS = 2_500L
    private const val GUESS_MS = 60_000L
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
