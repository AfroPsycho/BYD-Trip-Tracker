// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.nav.Spoken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * BYD head units keep the sound of navigation on a channel of its own, with its own volume, and play it
 * over the music. Only the old stream number leads there: the usual way of marking a sound as
 * guidance ends up on the media channel. Elsewhere the usual way is used.
 */
object NavSound {
    private const val BYD_NAVI = 14

    /** The number of the navigation channel, or null when this device has none. */
    val channel: Int? by lazy {
        try {
            AudioManager::class.java.getField("STREAM_NAVI").getInt(null)
        } catch (_: Throwable) {
            try {
                Class.forName("android.hardware.bydauto.AbsBYDAutoDevice")
                BYD_NAVI
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun attributes(context: Context, useChannel: Boolean = Prefs(context).voiceNavChannel): AudioAttributes {
        val stream = channel
        if (useChannel && stream != null) {
            try {
                return AudioAttributes.Builder().setLegacyStreamType(stream).build()
            } catch (_: Throwable) {
                // Not a number this firmware accepts.
            }
        }
        return AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}

enum class VoiceStatus {
    /** Not asked for yet, or still starting. */
    UNKNOWN,
    READY,

    /** There is a speech engine, but not for this language. */
    NO_LANGUAGE,

    /** The head unit has no speech engine. */
    NO_ENGINE,
}

/**
 * Speaks and turns the music down meanwhile. Turkish and English have their own voices inside the app;
 * should they not start, the head unit's speech engine is used. Main thread only.
 */
class Voice(private val context: Context, private val locale: Locale) {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = NavSound.attributes(context)
    private val pauses = Prefs(context).voicePausesMusic

    /** Only where the voice does not itself come out of the media channel. */
    private val lowers = !pauses && NavSound.channel != null && Prefs(context).voiceNavChannel
    private val focus = if (pauses) {
        // Asked for as a media sound: the car hands focus out per channel, and the music is on that one.
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .build()
    } else {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
    }

    private var own: BuiltInSpeech? = null
    private var system: SystemSpeech? = null

    /** Said as soon as the voice has started. */
    private var waiting: Spoken? = null
    private var closed = false

    init {
        _status.value = VoiceStatus.UNKNOWN
        own = BuiltInSpeech(
            context, if (locale.language == "tr") SpokenLanguage.TURKISH else SpokenLanguage.ENGLISH, attributes,
            onStarted = { ok ->
                if (ok) {
                    started(VoiceStatus.READY)
                } else {
                    own?.close()
                    own = null
                    useSystem()
                }
            },
            onFinished = ::release,
        )
    }

    private fun useSystem() {
        if (!closed) system = SystemSpeech(context, locale, attributes, ::started, ::release)
    }

    private fun started(status: VoiceStatus) {
        if (closed) return
        _status.value = status
        val first = waiting
        waiting = null
        if (status == VoiceStatus.READY && first != null) say(first)
    }

    /** A new sentence replaces the one being spoken: the older one is out of date by then. */
    fun say(s: Spoken) {
        if (closed) return
        if (_status.value != VoiceStatus.READY) {
            waiting = s
            return
        }
        audio.requestAudioFocus(focus)
        if (lowers) MusicVolume.down(context)
        own?.say(s) ?: system?.say(s.text)
    }

    fun say(text: String) = say(Spoken(listOf(text)))

    /** Gets a sentence ready that will probably be needed soon. */
    fun prepare(s: Spoken) {
        if (!closed && _status.value == VoiceStatus.READY) own?.prepare(s)
    }

    fun silence() {
        waiting = null
        own?.silence()
        system?.silence()
        release()
    }

    private fun release() {
        audio.abandonAudioFocusRequest(focus)
        if (lowers) MusicVolume.up()
    }

    fun close() {
        silence()
        closed = true
        own?.close()
        system?.close()
    }

    companion object {
        private val _status = MutableStateFlow(VoiceStatus.UNKNOWN)
        val status: StateFlow<VoiceStatus> = _status.asStateFlow()
    }
}

/** The speech engine of the head unit. */
private class SystemSpeech(
    context: Context,
    private val locale: Locale,
    private val attributes: AudioAttributes,
    private val onStarted: (VoiceStatus) -> Unit,
    private val onFinished: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var closed = false
    private var last = 0

    // The answer may come before the constructor returns, so it is looked at afterwards.
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { result -> main.post { started(result) } }

    private fun started(result: Int) {
        if (closed) return
        if (result != TextToSpeech.SUCCESS) {
            onStarted(VoiceStatus.NO_ENGINE)
            return
        }
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            onStarted(VoiceStatus.NO_LANGUAGE)
            return
        }
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = finished(id)

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = finished(id)
            override fun onError(id: String?, code: Int) = finished(id)
            override fun onStop(id: String?, interrupted: Boolean) = finished(id)
        })
        ready = true
        onStarted(VoiceStatus.READY)
    }

    fun say(text: String) {
        if (!ready) return
        last++
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), last.toString()) != TextToSpeech.SUCCESS) onFinished()
    }

    private fun finished(id: String?) {
        main.post { if (id == last.toString()) onFinished() }
    }

    fun silence() {
        if (ready) tts.stop()
    }

    fun close() {
        closed = true
        tts.shutdown()
    }
}
