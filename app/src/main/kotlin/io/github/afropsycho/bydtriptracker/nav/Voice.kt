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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class VoiceStatus {
    /** Not asked for yet, or still starting. */
    UNKNOWN,
    READY,

    /** There is a speech engine, but not for this language. */
    NO_LANGUAGE,

    /** The head unit has no speech engine. */
    NO_ENGINE,
}

/** Speaks through the head unit's own speech engine and turns the music down meanwhile. Main thread only. */
class Voice(context: Context, private val locale: Locale) {

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    /** Said as soon as the engine has started. */
    private var waiting: String? = null
    private var ready = false
    private var closed = false
    private var last = 0

    private val tts: TextToSpeech

    init {
        _status.value = VoiceStatus.UNKNOWN
        // The answer may come before the constructor returns, so it is looked at afterwards.
        tts = TextToSpeech(context.applicationContext) { result -> main.post { started(result) } }
    }

    private fun started(result: Int) {
        if (closed) return
        if (result != TextToSpeech.SUCCESS) {
            _status.value = VoiceStatus.NO_ENGINE
            return
        }
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            _status.value = VoiceStatus.NO_LANGUAGE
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
        _status.value = VoiceStatus.READY
        waiting?.let { say(it) }
        waiting = null
    }

    /** A new sentence replaces the one being spoken: the older one is out of date by then. */
    fun say(text: String) {
        if (closed) return
        if (!ready) {
            waiting = text
            return
        }
        last++
        audio.requestAudioFocus(focus)
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), last.toString()) != TextToSpeech.SUCCESS) {
            audio.abandonAudioFocusRequest(focus)
        }
    }

    private fun finished(id: String?) {
        main.post { if (id == last.toString()) audio.abandonAudioFocusRequest(focus) }
    }

    fun silence() {
        waiting = null
        if (ready) tts.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    fun close() {
        silence()
        closed = true
        tts.shutdown()
    }

    companion object {
        private val _status = MutableStateFlow(VoiceStatus.UNKNOWN)
        val status: StateFlow<VoiceStatus> = _status.asStateFlow()
    }
}
