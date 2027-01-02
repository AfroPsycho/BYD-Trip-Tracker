# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 AfroPsycho
# Vibe coded by AfroPsycho with Claude (Anthropic).

# Open source: names stay readable in error reports, and the car is read by name.
-dontobfuscate

# Only libraries are made smaller. The app itself is started in odd ways (from a shell, by other processes).
-keep class io.github.afropsycho.** { *; }

# The speech engine calls these from native code.
-keep class com.k2fsa.** { *; }

# Looked up by name at run time: without it no screen opens (lifecycle 2.8 asks Compose 1.6 this way).
-keep class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static *** getLocalLifecycleOwner();
}

# These also find things by name or from native code. Keeping them whole costs little.
-keep class androidx.lifecycle.** { *; }
-keep class androidx.room.** { *; }
-keep class org.maplibre.** { *; }
