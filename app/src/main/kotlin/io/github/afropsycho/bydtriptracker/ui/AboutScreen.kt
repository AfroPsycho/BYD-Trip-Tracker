// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.R

private val LICENSES = listOf(
    "AndroidX (Compose, Room, Lifecycle, Core) — Apache-2.0",
    "Kotlin and kotlinx.coroutines — Apache-2.0",
    "OkHttp — Apache-2.0",
    "Valhalla, valhalla-mobile — MIT",
    "MapLibre Native — BSD-2-Clause",
    "Turkish voice: Piper \"fettah\", recordings by Nabu Casa — CC0",
    "English voice: Piper \"kristin\", recordings from LibriVox — public domain",
    "Opening the surround view camera follows OverDrive, © 2026 Yash Srivastava — MIT",
    "sherpa-onnx — Apache-2.0, ONNX Runtime — MIT, espeak-ng — GPL-3.0-or-later",
    "ZXing core — Apache-2.0",
    "Map data © OpenStreetMap contributors — ODbL",
    "Navigation map: OpenFreeMap © OpenMapTiles",
    "Places and routes: Photon and Valhalla (OpenStreetMap), TomTom with your own key",
)

@Composable
fun AboutScreen() {
    var showQr by remember { mutableStateOf(false) }
    val releasesUrl = BuildConfig.REPO_URL + "/releases/latest"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), fontSize = 32.sp, fontWeight = FontWeight.Bold)

        Panel(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.about_version), BuildConfig.VERSION_NAME, Modifier.weight(1f))
                Stat(stringResource(R.string.about_released), BuildConfig.BUILD_DATE, Modifier.weight(1f))
            }
            BigButton(stringResource(R.string.btn_check_updates), { showQr = true }, Modifier.padding(top = 8.dp))
            Text(stringResource(R.string.about_update_hint), fontSize = 13.sp, color = AppColors.Muted)
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about_authors), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.credit_line), fontSize = 16.sp)
            Text("© 2026 AfroPsycho", fontSize = 14.sp, color = AppColors.Muted)
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about_source), fontWeight = FontWeight.SemiBold)
            Text(BuildConfig.REPO_URL, fontSize = 15.sp, color = AppColors.Speed)
            Text(stringResource(R.string.about_license), fontSize = 14.sp)
            Text(stringResource(R.string.about_warranty), fontSize = 13.sp, color = AppColors.Muted)
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about_libs), fontWeight = FontWeight.SemiBold)
            for (l in LICENSES) Text(l, fontSize = 14.sp)
            val context = LocalContext.current
            val notice = remember { context.assets.open("licenses/OverDrive-MIT.txt").bufferedReader().use { it.readText() } }
            Text(notice, fontSize = 12.sp, color = AppColors.Muted)
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about_disclaimer), fontSize = 13.sp, color = AppColors.Muted)
            Text(stringResource(R.string.about_privacy), fontSize = 13.sp, color = AppColors.Muted)
        }
    }

    if (showQr) {
        val bmp = remember { qrBitmap(releasesUrl).asImageBitmap() }
        AlertDialog(
            onDismissRequest = { showQr = false },
            title = { Text(stringResource(R.string.qr_title)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(
                        bitmap = bmp,
                        contentDescription = stringResource(R.string.qr_title),
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.size(280.dp),
                    )
                    Text(releasesUrl, fontSize = 13.sp)
                    Text(stringResource(R.string.qr_hint), fontSize = 13.sp, color = AppColors.Muted)
                }
            },
            confirmButton = { TextButton(onClick = { showQr = false }) { Text(stringResource(R.string.btn_close)) } },
        )
    }
}
