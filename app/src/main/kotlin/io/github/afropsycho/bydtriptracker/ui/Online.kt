// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.Message
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.afropsycho.bydtriptracker.R
import org.osmdroid.tileprovider.MapTileProviderBase
import org.osmdroid.views.MapView

/** Whether the network in use, if there is one, offers internet. */
fun isOnline(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

/** [isOnline], kept up to date. */
@Composable
internal fun rememberOnline(): Boolean {
    val context = LocalContext.current
    val cm = remember { context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    var online by remember { mutableStateOf(isOnline(context)) }
    DisposableEffect(cm) {
        val main = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online = true
            }

            override fun onLost(network: Network) {
                online = false
            }
        }
        // This one follows the network in use, so losing Wi-Fi while mobile data is up is no loss.
        cm.registerDefaultNetworkCallback(callback, main)
        onDispose { cm.unregisterNetworkCallback(callback) }
    }
    return online
}

/**
 * Without internet the map tiles are switched off, so the route is drawn on an empty background, and
 * a note says why. The same note appears when there is a network but every tile request fails.
 */
@Composable
fun BoxScope.OfflineMapNotice(map: MapView) {
    val online = rememberOnline()
    var failing by remember { mutableStateOf(false) }

    LaunchedEffect(online) {
        map.mapOverlay.isEnabled = online
        map.setUseDataConnection(online)
        failing = false
        map.invalidate()
    }
    DisposableEffect(map) {
        var misses = 0
        val handler = object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                if (msg.what == MapTileProviderBase.MAPTILE_SUCCESS_ID) {
                    misses = 0
                    failing = false
                } else if (msg.what == MapTileProviderBase.MAPTILE_FAIL_ID) {
                    misses++
                    if (misses >= FAILS_BEFORE_NOTICE) failing = true
                }
            }
        }
        val handlers = map.tileProvider.tileRequestCompleteHandlers
        handlers.add(handler)
        onDispose { handlers.remove(handler) }
    }

    if (!online || failing) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(10.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(AppColors.PanelHigh)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                stringResource(if (online) R.string.map_failed else R.string.map_offline),
                fontSize = 15.sp, color = AppColors.Warn,
            )
        }
    }
}

private const val FAILS_BEFORE_NOTICE = 6
