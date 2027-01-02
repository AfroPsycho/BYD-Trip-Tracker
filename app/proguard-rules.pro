# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 AfroPsycho
# Vibe coded by AfroPsycho with Claude (Anthropic).

# Open source: names stay readable in error reports, and the car is read by name.
-dontobfuscate

# Only libraries are made smaller. The app itself is started in odd ways (from a shell, by other processes).
-keep class io.github.afropsycho.** { *; }

# The speech engine calls these from native code.
-keep class com.k2fsa.** { *; }
