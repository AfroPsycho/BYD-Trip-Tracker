// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Geo
import io.github.afropsycho.bydtriptracker.core.nav.Phrases
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.RouteStep
import io.github.afropsycho.bydtriptracker.core.nav.Suggestion
import io.github.afropsycho.bydtriptracker.nav.MapServices
import io.github.afropsycho.bydtriptracker.nav.NavProblem
import io.github.afropsycho.bydtriptracker.nav.NavState
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.nav.SavedPlaces
import io.github.afropsycho.bydtriptracker.nav.Voice
import io.github.afropsycho.bydtriptracker.nav.VoiceStatus
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Search on the left, the map on the right; during guidance the next turn takes the place of the search. */
@Composable
fun NavScreen() {
    val context = LocalContext.current
    val nav by Navigator.state.collectAsStateWithLifecycle()
    val live by RecorderState.live.collectAsStateWithLifecycle()
    val services = remember { MapServices(context) }
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<Place?>(null) }
    var following by remember { mutableStateOf(true) }
    var addressJob by remember { mutableStateOf<Job?>(null) }

    val progress = nav.progress
    val fix = nav.fix
    val lat = live.lat
    val lon = live.lon
    val guiding = nav.route != null
    val car = when {
        // On the route the car is drawn on its line; as soon as it does not fit, where GPS says.
        progress != null && progress.onLine -> CarPose(progress.lat, progress.lon, live.headingDeg ?: 0.0, live.speedKmh)
        fix != null -> CarPose(fix.lat, fix.lon, fix.headingDeg ?: live.headingDeg ?: 0.0, live.speedKmh)
        lat != null && lon != null -> CarPose(lat, lon, live.headingDeg ?: 0.0, live.speedKmh)
        else -> null
    }
    val chosen = picked
    LaunchedEffect(guiding) { if (guiding) following = true }

    var lookAt by remember { mutableStateOf<Place?>(null) }

    // A search result can be far away, so the map goes there. A tapped point is on the map already.
    fun pick(p: Place?, look: Boolean = false) {
        picked = p
        lookAt = if (look) p else null
        following = p == null
    }

    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(380.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (nav.destination != null) {
                GuidancePanel(nav)
            } else {
                nav.arrivedAt?.let { ArrivedPanel(it) }
                if (chosen != null) {
                    PlacePanel(chosen, lat, lon, onClose = { addressJob?.cancel(); pick(null) }) {
                        addressJob?.cancel()
                        pick(null)
                        Navigator.start(context, chosen)
                    }
                } else {
                    SearchPanel(services, lat, lon) { pick(it, look = true) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp))) {
            val onMap = stringResource(R.string.nav_point_on_map)
            NavMap(
                car = car,
                route = nav.route,
                alongM = progress?.alongM ?: 0.0,
                driven = nav.driven,
                target = nav.destination ?: chosen,
                lookAt = lookAt,
                guiding = guiding,
                following = following,
                onMovedByHand = { following = false },
                onTap = { tapLat, tapLon ->
                    // During guidance a touch must not change where the car is going.
                    if (nav.destination == null) {
                        pick(Place(onMap, "", tapLat, tapLon))
                        addressJob?.cancel()
                        addressJob = scope.launch {
                            val address = services.addressAt(tapLat, tapLon)
                            if (address.isNotEmpty()) pick(Place(address, "", tapLat, tapLon))
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (!following) {
                BigButton(stringResource(R.string.nav_my_position), { following = true }, Modifier.align(Alignment.BottomStart).padding(12.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.SearchPanel(services: MapServices, lat: Double?, lon: Double?, onPick: (Place) -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val saved = remember { SavedPlaces(context) }
    var recent by remember { mutableStateOf(saved.recent) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Suggestion>?>(null) }
    var problem by remember { mutableStateOf<NavProblem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val liveSearch = remember { services.searchesWhileTyping }
    val noKey = remember { Prefs(context).tomTomKey.isEmpty() }

    fun find(typing: Boolean) {
        job?.cancel()
        val q = query.trim()
        if (q.length < MIN_LETTERS) {
            results = null
            busy = false
            return
        }
        job = scope.launch {
            if (typing) delay(TYPING_PAUSE_MS)
            busy = true
            val a = if (typing) services.suggest(q, lat, lon) else services.search(q, lat, lon)
            results = a.value ?: if (typing) results else emptyList()
            problem = a.problem
            busy = false
        }
    }

    fun open(s: Suggestion) {
        focus.clearFocus()
        job?.cancel()
        job = scope.launch {
            busy = true
            val a = services.locate(s)
            busy = false
            problem = a.problem
            a.value?.let(onPick)
        }
    }

    OutlinedTextField(
        value = query,
        onValueChange = {
            query = it
            problem = null
            if (liveSearch) find(typing = true) else if (it.isBlank()) results = null
        },
        label = { Text(stringResource(R.string.nav_search)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            focus.clearFocus()
            find(typing = false)
        }),
        modifier = Modifier.fillMaxWidth(),
    )
    if (query.isNotBlank()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton(
                stringResource(R.string.nav_search_go),
                {
                    focus.clearFocus()
                    find(typing = false)
                },
                Modifier.weight(1f),
            )
            BigOutlinedButton(
                stringResource(R.string.nav_clear),
                {
                    job?.cancel()
                    query = ""
                    results = null
                    problem = null
                    busy = false
                },
            )
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton(
                stringResource(R.string.nav_home),
                { saved.home?.let(onPick) ?: run { hint = R.string.nav_home_unset } },
                Modifier.weight(1f),
            )
            BigButton(
                stringResource(R.string.nav_work),
                { saved.work?.let(onPick) ?: run { hint = R.string.nav_work_unset } },
                Modifier.weight(1f),
            )
        }
    }
    if (noKey) Text(stringResource(R.string.nav_no_key), fontSize = 13.sp, color = AppColors.Warn)
    hint?.let { Text(stringResource(it), fontSize = 14.sp, color = AppColors.Warn) }
    if (busy) Text(stringResource(R.string.nav_searching), fontSize = 14.sp, color = AppColors.Muted)
    problem?.let { ProblemText(it, helped = results?.isNotEmpty() == true) }

    val found = results
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (found != null) {
            if (found.isEmpty() && !busy && problem == null) {
                item { Text(stringResource(R.string.nav_nothing_found), fontSize = 15.sp, color = AppColors.Muted) }
            }
            items(found) { s -> PlaceRow(s.title, s.detail, s.distanceM?.let { navDistance(it) }) { open(s) } }
        } else if (recent.isNotEmpty()) {
            item { Text(stringResource(R.string.nav_recent), fontSize = 14.sp, color = AppColors.Muted) }
            items(recent) { p ->
                val d = if (lat != null && lon != null) navDistance(Geo.distanceM(lat, lon, p.lat, p.lon)) else null
                PlaceRow(p.name, p.detail, d) { onPick(p) }
            }
            item {
                BigOutlinedButton(stringResource(R.string.nav_clear_recent), {
                    saved.clearRecent()
                    recent = emptyList()
                })
            }
        } else {
            item { Text(stringResource(R.string.nav_tap_hint), fontSize = 15.sp, color = AppColors.Muted) }
        }
    }
}

private const val MIN_LETTERS = 3
private const val TYPING_PAUSE_MS = 600L

@Composable
private fun PlaceRow(title: String, detail: String, distance: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AppColors.Panel).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) {
                Text(detail, fontSize = 13.sp, color = AppColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (distance != null) Text(distance, fontSize = 14.sp, color = AppColors.Muted, modifier = Modifier.padding(start = 8.dp))
    }
}

/** A chosen place: drive there, or keep it as home or work. */
@Composable
private fun PlacePanel(place: Place, lat: Double?, lon: Double?, onClose: () -> Unit, onGo: () -> Unit) {
    val context = LocalContext.current
    val saved = remember { SavedPlaces(context) }
    var note by remember(place.lat, place.lon) { mutableStateOf<Int?>(null) }
    Panel(Modifier.fillMaxWidth()) {
        Text(place.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (place.detail.isNotEmpty()) Text(place.detail, fontSize = 15.sp, color = AppColors.Muted)
        if (lat != null && lon != null) {
            Text(
                stringResource(R.string.nav_straight_line, navDistance(Geo.distanceM(lat, lon, place.lat, place.lon))),
                fontSize = 14.sp, color = AppColors.Muted,
            )
        }
        BigButton(stringResource(R.string.nav_go), onGo, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigOutlinedButton(
                stringResource(R.string.nav_set_home),
                {
                    saved.home = place
                    note = R.string.nav_home_saved
                },
                Modifier.weight(1f),
            )
            BigOutlinedButton(
                stringResource(R.string.nav_set_work),
                {
                    saved.work = place
                    note = R.string.nav_work_saved
                },
                Modifier.weight(1f),
            )
        }
        note?.let { Text(stringResource(it), fontSize = 14.sp, color = AppColors.Accent) }
        BigOutlinedButton(stringResource(R.string.nav_back), onClose, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ArrivedPanel(place: Place) {
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.nav_arrived), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = AppColors.Accent)
        Text(place.name, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        BigOutlinedButton(stringResource(R.string.nav_ok), { Navigator.stop() })
    }
}

@Composable
private fun GuidancePanel(nav: NavState) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val voice by Voice.status.collectAsStateWithLifecycle()
    var muted by remember { mutableStateOf(prefs.navMuted) }
    val phrases = remember { Phrases(LocaleHelper.resolve(prefs.language).language == "tr") }
    val p = nav.progress

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            nav.calculating -> Panel(Modifier.fillMaxWidth()) { Text(stringResource(R.string.nav_calculating), fontSize = 20.sp) }
            nav.rerouting -> Panel(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.nav_rerouting), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Warn)
            }
            p?.next != null -> NextTurn(p.next!!, p.nextInM, p.then, phrases)
        }
        if (p != null) {
            Panel(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                    Stat(stringResource(R.string.nav_remaining), navDistance(p.remainingM), Modifier.weight(1f))
                    Stat(stringResource(R.string.nav_time_left), Fmt.minutes((p.remainingS * 1000).toLong()), Modifier.weight(1f))
                    Stat(
                        stringResource(R.string.nav_eta),
                        Fmt.timeOfDay(System.currentTimeMillis() + (p.remainingS * 1000).toLong()), Modifier.weight(1f),
                    )
                }
                Text(nav.destination?.name ?: "", fontSize = 14.sp, color = AppColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (nav.traffic) Text(stringResource(R.string.nav_with_traffic), fontSize = 13.sp, color = AppColors.Muted)
            }
        }
        nav.problem?.let { problem ->
            ProblemText(problem, helped = nav.route != null && !nav.rerouting)
            if (nav.route == null && !nav.calculating) {
                BigButton(stringResource(R.string.nav_retry), { Navigator.retry() }, Modifier.fillMaxWidth())
            }
        }
        if (!muted) VoiceWarning(voice)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigOutlinedButton(
                stringResource(if (muted) R.string.nav_voice_on else R.string.nav_voice_off),
                {
                    muted = !muted
                    Navigator.setMuted(context, muted)
                },
                Modifier.weight(1f),
            )
            BigButton(stringResource(R.string.nav_end), { Navigator.stop() }, Modifier.weight(1f), danger = true)
        }
    }
}

@Composable
private fun NextTurn(step: RouteStep, inM: Double, then: RouteStep?, phrases: Phrases) {
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ManeuverArrow(step.maneuver, AppColors.Accent, Modifier.size(104.dp))
            Text(navDistance(inM), fontSize = 44.sp, fontWeight = FontWeight.Bold)
        }
        Text(phrases.sentence(step, null, null).parts[0].trimEnd('.', ','), fontSize = 19.sp)
        if (step.road.isNotEmpty()) {
            Text(step.road, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (then != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.nav_then), fontSize = 16.sp, color = AppColors.Muted)
                ManeuverArrow(then.maneuver, AppColors.Muted, Modifier.size(36.dp))
            }
        }
    }
}

/** [helped]: there is a result anyway, from the other service. */
@Composable
fun ProblemText(problem: NavProblem, helped: Boolean) {
    val text = when (problem) {
        NavProblem.OFFLINE -> R.string.nav_err_offline
        NavProblem.BAD_KEY -> if (helped) R.string.nav_err_key_helped else R.string.nav_err_key
        NavProblem.LIMIT -> if (helped) R.string.nav_err_limit_helped else R.string.nav_err_limit
        NavProblem.SERVICE -> if (helped) R.string.nav_err_service_helped else R.string.nav_err_service
        NavProblem.NO_ROUTE -> if (helped) R.string.nav_err_service_helped else R.string.nav_err_no_route
        NavProblem.NO_POSITION -> R.string.nav_err_no_position
    }
    Text(stringResource(text), fontSize = 15.sp, color = AppColors.Warn)
}

@Composable
fun VoiceWarning(status: VoiceStatus) {
    val text = when (status) {
        VoiceStatus.NO_ENGINE -> R.string.nav_voice_no_engine
        VoiceStatus.NO_LANGUAGE -> R.string.nav_voice_no_language
        else -> return
    }
    Text(stringResource(text), fontSize = 14.sp, color = AppColors.Warn)
}

/** Rounded the way a road sign is: 430 m, 1.2 km, 38 km. */
private fun navDistance(m: Double): String = when {
    m < 995 -> "${(m / 10).roundToInt() * 10} m"
    m < 20_000 -> Fmt.num(m / 1000) + " km"
    else -> Fmt.num(m / 1000, 0) + " km"
}
