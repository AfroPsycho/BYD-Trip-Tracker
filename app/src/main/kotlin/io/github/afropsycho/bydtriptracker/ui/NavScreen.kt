// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import io.github.afropsycho.bydtriptracker.core.nav.MapsLink
import io.github.afropsycho.bydtriptracker.core.nav.Phrases
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.PlaceBook
import io.github.afropsycho.bydtriptracker.core.nav.PlaceNames
import io.github.afropsycho.bydtriptracker.core.nav.RouteStep
import io.github.afropsycho.bydtriptracker.core.nav.SavedPlace
import io.github.afropsycho.bydtriptracker.core.nav.Stops
import io.github.afropsycho.bydtriptracker.core.nav.Suggestion
import io.github.afropsycho.bydtriptracker.nav.BotLink
import io.github.afropsycho.bydtriptracker.nav.IncomingRoute
import io.github.afropsycho.bydtriptracker.nav.IncomingRoutes
import io.github.afropsycho.bydtriptracker.nav.MapServices
import io.github.afropsycho.bydtriptracker.nav.NavProblem
import io.github.afropsycho.bydtriptracker.nav.NavState
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.nav.PlaceStore
import io.github.afropsycho.bydtriptracker.nav.RecentPlaces
import io.github.afropsycho.bydtriptracker.nav.Voice
import io.github.afropsycho.bydtriptracker.nav.VoiceStatus
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Search on the left, the map on the right; during guidance the next turn takes the place of the search. */
@Composable
fun NavScreen(
    /** Open the keyboard at once. */
    focusSearch: Boolean = false,
    /** A place to begin with. */
    first: Place? = null,
    /** Not null where there is also a view with nothing but the map. */
    onMapOnly: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val nav by Navigator.state.collectAsStateWithLifecycle()
    val live by RecorderState.live.collectAsStateWithLifecycle()
    val services = remember { MapServices(context) }
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf(first) }
    var following by remember { mutableStateOf(first == null) }
    var addressJob by remember { mutableStateOf<Job?>(null) }
    val incoming by IncomingRoutes.waiting.collectAsStateWithLifecycle()
    // The list of stops while the person works on it; null when it is not open.
    var draft by remember { mutableStateOf<List<Place>?>(null) }
    var adding by remember { mutableStateOf(false) }
    // The stops of the guidance as the list knows them, to notice one that was reached meanwhile.
    var known by remember { mutableStateOf<List<Place>>(emptyList()) }

    val progress = nav.progress
    val lat = live.lat
    val lon = live.lon
    val guiding = nav.route != null
    val car = carPose(nav, live)
    val chosen = picked
    LaunchedEffect(guiding) { if (guiding) following = true }
    LaunchedEffect(nav.stops) {
        val reached = known.filter { it !in nav.stops }
        known = nav.stops
        draft?.let { d -> draft = d.filter { it !in reached }.takeIf { it.isNotEmpty() || reached.isEmpty() } }
    }

    var lookAt by remember { mutableStateOf(first) }

    // A search result can be far away, so the map goes there. A tapped point is on the map already.
    fun pick(p: Place?, look: Boolean = false) {
        picked = p
        lookAt = if (look) p else null
        following = p == null
    }

    SideBySide(
        panel = {
            val list = draft
            when {
                chosen != null -> PlacePanel(
                    chosen, lat, lon,
                    onClose = { addressJob?.cancel(); pick(null) },
                    // With guidance running or a list open, a place can only become a stop.
                    onGo = if (nav.destination != null || list != null) null else {
                        {
                            addressJob?.cancel()
                            pick(null)
                            Navigator.start(context, listOf(named(chosen)))
                        }
                    },
                    onAddStop = if ((list ?: nav.stops).size >= Stops.MAX) null else {
                        {
                            addressJob?.cancel()
                            pick(null)
                            adding = false
                            val old = list ?: nav.stops
                            // On the way it is most likely a stop before the destination.
                            draft = if (nav.destination != null && old.isNotEmpty()) old.dropLast(1) + named(chosen) + old.last() else old + named(chosen)
                        }
                    },
                )
                adding -> SearchPanel(services, lat, lon, onBack = { adding = false }, onStops = { found ->
                    adding = false
                    draft = ((list ?: nav.stops) + found).take(Stops.MAX)
                }) { pick(it, look = true) }
                list != null -> StopsPanel(
                    list, nav.stopsDone, running = nav.destination != null,
                    onChange = { draft = it },
                    onAdd = { adding = true },
                    onDone = {
                        draft = null
                        following = true
                        if (nav.destination == null) Navigator.start(context, list) else if (list != nav.stops) Navigator.change(list)
                    },
                    onCancel = { draft = null },
                )
                nav.destination != null -> {
                    incoming?.let { IncomingPanel(it) }
                    GuidancePanel(nav) { draft = nav.stops }
                }
                else -> {
                    incoming?.let { IncomingPanel(it) }
                    nav.arrivedAt?.let { ArrivedPanel(it) }
                    SearchPanel(services, lat, lon, onBack = null, onStops = { draft = it.take(Stops.MAX) }, focusNow = focusSearch) { pick(it, look = true) }
                }
            }
        },
        map = {
            val onMap = stringResource(R.string.nav_point_on_map)
            NavMap(
                car = car,
                route = nav.route,
                alongM = progress?.alongM ?: 0.0,
                driven = nav.driven,
                stops = draft ?: nav.stops,
                firstStop = nav.stopsDone + 1,
                target = chosen,
                lookAt = lookAt,
                guiding = guiding,
                following = following,
                onMovedByHand = { following = false },
                onTap = { tapLat, tapLon ->
                    // During guidance a touch on the map means nothing, unless stops are being added.
                    if (nav.destination == null || draft != null) {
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
            Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onMapOnly != null) SmallButton(stringResource(R.string.map_only), onClick = onMapOnly)
                SmallButton(stringResource(R.string.map_float)) { floatMap(context) }
            }
        },
    )
}

/** The panel beside the map, or below it where the window is narrow, as in half of a split screen. */
@Composable
private fun SideBySide(panel: @Composable ColumnScope.() -> Unit, map: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
        if (maxWidth >= WIDE) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.width(380.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp), content = panel)
                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)), content = map)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(0.7f).fillMaxWidth().clip(RoundedCornerShape(12.dp)), content = map)
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), content = panel)
            }
        }
    }
}

private val WIDE = 700.dp

/** Opens the small map over the home screen, or asks for the permission it needs. */
internal fun floatMap(context: Context) {
    if (!FloatingMap.open(context)) return askForOverlay(context)
    try {
        // Not only this screen to the back: below it may be the other one of the app, where the small map hides.
        context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: RuntimeException) {
        (context as? Activity)?.moveTaskToBack(true)
    }
}

@Composable
private fun ColumnScope.SearchPanel(
    services: MapServices,
    lat: Double?,
    lon: Double?,
    /** Not null when a stop is being looked for. */
    onBack: (() -> Unit)?,
    /** A link with several stops was entered. */
    onStops: (List<Place>) -> Unit,
    focusNow: Boolean = false,
    onPick: (Place) -> Unit,
) {
    val context = LocalContext.current
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (focusNow) field.requestFocus() }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val recents = remember { RecentPlaces(context) }
    var recent by remember { mutableStateOf(recents.all) }
    val book = rememberPlaces()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Suggestion>?>(null) }
    var problem by remember { mutableStateOf<NavProblem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val liveSearch = remember { services.searchesWhileTyping }
    val noKey = remember { Prefs(context).tomTomKey.isEmpty() }

    fun link(url: String) {
        focus.clearFocus()
        job?.cancel()
        job = scope.launch {
            busy = true
            hint = null
            val a = services.openLink(url, lat, lon)
            busy = false
            problem = a.problem
            val found = a.value
            if (found == null) {
                if (a.problem == null) hint = R.string.nav_link_empty
                return@launch
            }
            query = ""
            val stops = Stops.withoutStart(found.first, found.second, lat, lon)
            if (stops.size == 1) onPick(stops[0]) else onStops(stops)
        }
    }

    fun find(typing: Boolean) {
        job?.cancel()
        val q = query.trim()
        val url = MapsLink.find(q)
        if (url != null) {
            link(url)
            return
        }
        val c = MapsLink.coordinates(q)
        val cLat = c?.lat
        val cLon = c?.lon
        if (c != null && cLat != null && cLon != null) {
            if (!typing) onPick(Place(c.name, "", cLat, cLon))
            return
        }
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
            // A pasted link is opened at once.
            if (liveSearch || it.length > 20 && MapsLink.find(it) != null) find(typing = true) else if (it.isBlank()) results = null
        },
        label = { Text(stringResource(R.string.nav_search)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            focus.clearFocus()
            find(typing = false)
        }),
        modifier = Modifier.fillMaxWidth().focusRequester(field),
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
                { book[PlaceNames.HOME]?.let { onPick(it.toPlace()) } ?: run { hint = R.string.nav_home_unset } },
                Modifier.weight(1f),
            )
            BigButton(
                stringResource(R.string.nav_work),
                { book[PlaceNames.WORK]?.let { onPick(it.toPlace()) } ?: run { hint = R.string.nav_work_unset } },
                Modifier.weight(1f),
            )
        }
    }
    onBack?.let { BigOutlinedButton(stringResource(R.string.nav_back), it, Modifier.fillMaxWidth()) }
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
            return@LazyColumn
        }
        val others = book.places.filter { it.id != PlaceNames.HOME && it.id != PlaceNames.WORK }
        fun away(p: Place) = if (lat != null && lon != null) navDistance(Geo.distanceM(lat, lon, p.lat, p.lon)) else null
        if (others.isNotEmpty()) {
            item { Text(stringResource(R.string.nav_saved), fontSize = 14.sp, color = AppColors.Muted) }
            items(others) { p -> PlaceRow(p.name, "", away(p.toPlace())) { onPick(p.toPlace()) } }
        }
        if (recent.isNotEmpty()) {
            item { Text(stringResource(R.string.nav_recent), fontSize = 14.sp, color = AppColors.Muted) }
            items(recent) { p -> PlaceRow(p.name, p.detail, away(p)) { onPick(p) } }
            item {
                BigOutlinedButton(stringResource(R.string.nav_clear_recent), {
                    recents.clear()
                    recent = emptyList()
                })
            }
        }
        if (others.isEmpty() && recent.isEmpty()) {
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

/** A place that is saved goes by the name it was saved under. */
private fun named(p: Place): Place = PlaceStore.book.value.places.firstOrNull { it.lat == p.lat && it.lon == p.lon }?.toPlace() ?: p

/** The saved places, as they are now. */
@Composable
internal fun rememberPlaces(): PlaceBook {
    val context = LocalContext.current
    remember { PlaceStore.load(context) }
    val book by PlaceStore.book.collectAsStateWithLifecycle()
    return book
}

/** A chosen place: drive there, make it a stop, or keep it under a name. */
@Composable
private fun ColumnScope.PlacePanel(
    place: Place,
    lat: Double?,
    lon: Double?,
    onClose: () -> Unit,
    /** Null when guidance cannot start from here. */
    onGo: (() -> Unit)?,
    /** Null when the list of stops is full. */
    onAddStop: (() -> Unit)?,
) {
    val context = LocalContext.current
    val book = rememberPlaces()
    var note by remember(place.lat, place.lon) { mutableStateOf<Int?>(null) }
    var naming by remember(place.lat, place.lon) { mutableStateOf(false) }
    val saved = book.places.firstOrNull { it.lat == place.lat && it.lon == place.lon }
    val home = stringResource(R.string.nav_home)
    val work = stringResource(R.string.nav_work)

    fun save(name: String) = PlaceStore.update(context) { it.put(name, place.lat, place.lon) }

    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Panel(Modifier.fillMaxWidth()) {
            Text(saved?.name ?: place.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (place.detail.isNotEmpty()) Text(place.detail, fontSize = 15.sp, color = AppColors.Muted)
            if (lat != null && lon != null) {
                Text(
                    stringResource(R.string.nav_straight_line, navDistance(Geo.distanceM(lat, lon, place.lat, place.lon))),
                    fontSize = 14.sp, color = AppColors.Muted,
                )
            }
            onGo?.let { BigButton(stringResource(R.string.nav_go), it, Modifier.fillMaxWidth()) }
            if (onAddStop != null) {
                val label = stringResource(R.string.nav_add_stop)
                if (onGo == null) BigButton(label, onAddStop, Modifier.fillMaxWidth()) else BigOutlinedButton(label, onAddStop, Modifier.fillMaxWidth())
            } else {
                Text(stringResource(R.string.nav_stops_full, Stops.MAX), fontSize = 14.sp, color = AppColors.Warn)
            }
            when {
                naming -> NameEditor(place, saved, book, onDone = { naming = false })
                saved != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigOutlinedButton(stringResource(R.string.nav_rename), { naming = true }, Modifier.weight(1f))
                    BigOutlinedButton(
                        stringResource(R.string.btn_delete),
                        {
                            PlaceStore.update(context) { it.delete(saved.id) }
                            BotLink.hurry()
                            note = R.string.nav_place_deleted
                        },
                        Modifier.weight(1f),
                    )
                }
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BigOutlinedButton(
                            stringResource(R.string.nav_set_home),
                            {
                                save(home)
                                BotLink.hurry()
                                note = R.string.nav_home_saved
                            },
                            Modifier.weight(1f),
                        )
                        BigOutlinedButton(
                            stringResource(R.string.nav_set_work),
                            {
                                save(work)
                                BotLink.hurry()
                                note = R.string.nav_work_saved
                            },
                            Modifier.weight(1f),
                        )
                    }
                    BigOutlinedButton(stringResource(R.string.nav_save_as), { naming = true }, Modifier.fillMaxWidth())
                }
            }
            note?.let { Text(stringResource(it), fontSize = 14.sp, color = AppColors.Accent) }
            BigOutlinedButton(stringResource(R.string.nav_back), onClose, Modifier.fillMaxWidth())
        }
    }
}

/** Asks for the name of a place, new or [saved] already. A name that is taken needs a second yes. */
@Composable
private fun NameEditor(place: Place, saved: SavedPlace?, book: PlaceBook, onDone: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var name by remember { mutableStateOf(saved?.name ?: "") }
    val id = PlaceNames.id(name)
    val taken = book[id]?.takeIf { it != saved }

    fun save() {
        if (id.isEmpty()) return
        focus.clearFocus()
        PlaceStore.update(context) { b ->
            // The other place of this name was to be replaced.
            val old = if (saved != null && saved.id != id) b.delete(saved.id) else b
            old.put(name, place.lat, place.lon)
        }
        BotLink.hurry()
        onDone()
    }

    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(PlaceNames.MAX_LENGTH) },
        label = { Text(stringResource(R.string.nav_place_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (taken == null) save() else focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth(),
    )
    if (taken != null) Text(stringResource(R.string.nav_name_taken, taken.name), fontSize = 14.sp, color = AppColors.Warn)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigOutlinedButton(stringResource(R.string.btn_no), onDone, Modifier.weight(1f))
        BigButton(stringResource(if (taken != null) R.string.nav_replace else R.string.nav_save), { save() }, Modifier.weight(1f))
    }
}

/** The stops in driving order; the last one is the destination. The route always starts at the car. */
@Composable
private fun ColumnScope.StopsPanel(
    stops: List<Place>,
    /** Stops that were already reached. */
    done: Int,
    running: Boolean,
    onChange: (List<Place>) -> Unit,
    onAdd: () -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    fun swap(i: Int, j: Int) = onChange(stops.toMutableList().also { it[i] = stops[j]; it[j] = stops[i] })

    Text(stringResource(R.string.nav_stops), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.nav_stops_hint), fontSize = 13.sp, color = AppColors.Muted)
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(stops) { i, p ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AppColors.Panel).padding(start = 12.dp, top = 8.dp, end = 4.dp),
            ) {
                Text("${done + i + 1}. ${p.name}", fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (i > 0) RowButton("↑") { swap(i, i - 1) }
                    if (i < stops.lastIndex) RowButton("↓") { swap(i, i + 1) }
                    RowButton("✕") { onChange(stops.filterIndexed { k, _ -> k != i }) }
                }
            }
        }
    }
    if (stops.size < Stops.MAX) {
        BigOutlinedButton(stringResource(R.string.nav_add_another), onAdd, Modifier.fillMaxWidth())
    } else {
        Text(stringResource(R.string.nav_stops_full, Stops.MAX), fontSize = 14.sp, color = AppColors.Warn)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigOutlinedButton(stringResource(R.string.btn_no), onCancel, Modifier.weight(1f))
        if (stops.isNotEmpty()) {
            BigButton(stringResource(if (running) R.string.nav_apply else R.string.incoming_start), onDone, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RowButton(sign: String, onClick: () -> Unit) {
    Box(Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(sign, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = AppColors.Speed)
    }
}

/** A route that came from Telegram, or the rest of one that was cut off, and was not answered in its window. */
@Composable
private fun IncomingPanel(route: IncomingRoute) {
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth()) {
        Text(
            stringResource(if (route.target != null) R.string.incoming_waiting else R.string.resume_waiting),
            fontSize = 14.sp, color = AppColors.Accent, fontWeight = FontWeight.SemiBold,
        )
        Text(
            route.stops.last().name + if (route.stops.size > 1) "  ·  " + stringResource(R.string.incoming_count, route.stops.size) else "",
            fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigOutlinedButton(stringResource(R.string.btn_no), { IncomingRoutes.refuse(context) }, Modifier.weight(1f))
            BigButton(stringResource(R.string.incoming_start), { IncomingRoutes.accept(context) }, Modifier.weight(1f))
        }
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
private fun GuidancePanel(nav: NavState, onStops: () -> Unit) {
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
        if (nav.stops.size > 1) {
            Panel(Modifier.fillMaxWidth()) {
                val next = nav.stops.first()
                Text(
                    stringResource(R.string.nav_next_stop, nav.stopsDone + 1, nav.stopsDone + nav.stops.size) +
                        (p?.let { "  ·  " + navDistance(it.toStopM) } ?: ""),
                    fontSize = 14.sp, color = AppColors.Muted,
                )
                Text(next.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            BigOutlinedButton(stringResource(R.string.nav_stops), onStops, Modifier.weight(1f))
            if (nav.stops.size > 1) BigOutlinedButton(stringResource(R.string.nav_skip), { Navigator.skipStop() }, Modifier.weight(1f))
        }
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
internal fun navDistance(m: Double): String = when {
    m < 995 -> "${(m / 10).roundToInt() * 10} m"
    m < 20_000 -> Fmt.num(m / 1000) + " km"
    else -> Fmt.num(m / 1000, 0) + " km"
}
