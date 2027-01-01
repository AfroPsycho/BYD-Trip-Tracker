// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager

/** A Context that answers GRANTED for every android.permission.BYDAUTO_* check. Read only. */
internal class PermissiveContext(base: Context) : ContextWrapper(base) {
    // Outside an app there is no application, and the vehicle classes ask for it.
    override fun getApplicationContext(): Context = super.getApplicationContext() ?: this

    private fun ours(p: String?) = p != null && p.startsWith("android.permission.BYDAUTO_")
    override fun enforceCallingOrSelfPermission(permission: String, message: String?) {
        if (!ours(permission)) super.enforceCallingOrSelfPermission(permission, message)
    }
    override fun enforceCallingPermission(permission: String, message: String?) {
        if (!ours(permission)) super.enforceCallingPermission(permission, message)
    }
    override fun enforcePermission(permission: String, pid: Int, uid: Int, message: String?) {
        if (!ours(permission)) super.enforcePermission(permission, pid, uid, message)
    }
    override fun checkCallingOrSelfPermission(permission: String): Int =
        if (ours(permission)) PackageManager.PERMISSION_GRANTED
        else super.checkCallingOrSelfPermission(permission)
    override fun checkCallingPermission(permission: String): Int =
        if (ours(permission)) PackageManager.PERMISSION_GRANTED
        else super.checkCallingPermission(permission)
    override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
        if (ours(permission)) PackageManager.PERMISSION_GRANTED
        else super.checkPermission(permission, pid, uid)
}
