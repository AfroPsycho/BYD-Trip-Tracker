// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.R

/** The question behind "Merge" on the notification. Nothing is merged without a yes. */
class ConfirmMergeActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setMessage(R.string.confirm_merge)
            .setPositiveButton(R.string.btn_yes) { _, _ ->
                RecordingService.start(
                    this,
                    Intent(this, RecordingService::class.java)
                        .setAction(RecordingService.ACTION_MERGE)
                        .putExtra(RecordingService.EXTRA_FIRST, intent.getLongExtra(RecordingService.EXTRA_FIRST, -1))
                        .putExtra(RecordingService.EXTRA_SECOND, intent.getLongExtra(RecordingService.EXTRA_SECOND, -1)),
                )
            }
            .setNegativeButton(R.string.btn_no, null)
            .setOnDismissListener { finish() }
            .show()
    }
}
