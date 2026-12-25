// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.nav.BotLink
import io.github.afropsycho.bydtriptracker.nav.BotStatus
import io.github.afropsycho.bydtriptracker.nav.PairResult
import kotlinx.coroutines.launch

/** Pairs the app with the person's own Telegram bot and says whether the car reaches it. */
@Composable
fun BotSettingsPanel() {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val status by BotLink.status.collectAsStateWithLifecycle()
    var address by remember { mutableStateOf(BotLink.address(context)) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PairResult?>(null) }
    val paired = status != BotStatus.NOT_PAIRED

    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.set_bot), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.set_bot_hint), fontSize = 13.sp, color = AppColors.Muted)
        val (text, color) = when (status) {
            BotStatus.NOT_PAIRED -> R.string.bot_not_paired to AppColors.Muted
            BotStatus.CONNECTING -> R.string.bot_connecting to AppColors.Muted
            BotStatus.CONNECTED -> R.string.bot_connected to AppColors.Accent
            BotStatus.OFFLINE -> R.string.bot_offline to AppColors.Warn
            BotStatus.UNREACHABLE -> R.string.bot_unreachable to AppColors.Warn
            BotStatus.REJECTED -> R.string.bot_rejected to AppColors.Warn
            BotStatus.NOT_A_BOT -> R.string.bot_not_a_bot to AppColors.Warn
        }
        Text(stringResource(text), fontSize = 15.sp, color = color)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it; result = null },
                label = { Text(stringResource(R.string.set_bot_address)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.weight(2f),
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it; result = null },
                label = { Text(stringResource(R.string.set_bot_code)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Without a code only the address changes, for a bot that moved.
            BigButton(stringResource(if (paired && code.isBlank()) R.string.set_bot_save else R.string.set_bot_pair), {
                if (!busy) {
                    busy = true
                    focus.clearFocus()
                    scope.launch {
                        result = BotLink.pair(context, address, code)
                        if (result == PairResult.OK) {
                            code = ""
                            address = BotLink.address(context)
                        }
                        busy = false
                    }
                }
            })
            if (paired) {
                BigOutlinedButton(stringResource(R.string.set_bot_unpair), {
                    BotLink.unpair(context)
                    result = null
                })
            }
        }
        if (busy) Text(stringResource(R.string.bot_connecting), fontSize = 14.sp, color = AppColors.Muted)
        result?.let {
            val (said, good) = when (it) {
                PairResult.OK -> R.string.pair_ok to true
                PairResult.BAD_ADDRESS -> R.string.pair_bad_address to false
                PairResult.WRONG_CODE -> R.string.pair_wrong_code to false
                PairResult.OFFLINE -> R.string.bot_offline to false
                PairResult.UNREACHABLE -> R.string.bot_unreachable to false
                PairResult.NOT_A_BOT -> R.string.bot_not_a_bot to false
            }
            Text(stringResource(said), fontSize = 14.sp, color = if (good) AppColors.Accent else AppColors.Warn)
        }
    }
}
