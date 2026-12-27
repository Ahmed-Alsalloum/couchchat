package com.diriktv.sidekick.player

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.result.contract.ActivityResultContracts
import com.diriktv.sidekick.R

/**
 * Speech to text for the chat box. The TV's speech service is used directly, so the words show up
 * while they're being said; if the TV doesn't offer that (or it won't start), its full-screen voice
 * prompt is used instead.
 */
internal class SpeechInput(private val act: PlayerActivity, private val listener: Listener) {
    interface Listener {
        fun onListening()
        /** The words heard so far; [final] once the speaker has finished. */
        fun onText(text: String, final: Boolean)
        /** Listening ended without words, and why. */
        fun onProblem(message: Int)
        fun onLevel(level: Float) {}
    }

    private val prompt = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    private val hasService = SpeechRecognizer.isRecognitionAvailable(act)
    private val hasPrompt = prompt.resolveActivity(act.packageManager) != null
    val available get() = hasService || hasPrompt

    var listening = false
        private set
    /** Another screen (a permission question, the voice prompt) is in front for a moment. */
    var away = false
        private set(v) {
            field = v
            act.holdPip = v
        }
    private var language: String? = null
    private var recognizer: SpeechRecognizer? = null
    /** The service has got as far as hearing something, so a failure now isn't a missing service. */
    private var ready = false
    private var volume = -1f

    private val permission = act.activityResultRegistry.register("chat-mic", ActivityResultContracts.RequestPermission()) { ok ->
        away = false
        when {
            ok -> listen()
            hasPrompt -> askPrompt()
            else -> listener.onProblem(R.string.composer_mic_denied)
        }
    }
    private val voicePrompt = act.activityResultRegistry.register("chat-voice", ActivityResultContracts.StartActivityForResult()) { r ->
        away = false
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (text.isNullOrBlank()) listener.onProblem(R.string.composer_not_heard) else listener.onText(text, true)
    }

    /** Starts listening in [lang] (a tag such as "ar-SA"), or the TV's own language when null. */
    fun start(lang: String?) {
        if (listening || away) return
        language = lang
        when {
            !hasService && !hasPrompt -> listener.onProblem(R.string.composer_no_speech)
            !hasService -> askPrompt()
            act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
            else -> {
                away = true
                runCatching { permission.launch(Manifest.permission.RECORD_AUDIO) }
                    .onFailure { away = false; listener.onProblem(R.string.composer_mic_denied) }
            }
        }
    }

    private fun intent() = Intent(prompt).apply {
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, act.packageName)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        language?.let {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, it)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, it)
        }
    }

    private fun askPrompt() {
        away = true
        runCatching { voicePrompt.launch(intent()) }
            .onFailure { away = false; listener.onProblem(R.string.composer_no_speech) }
    }

    private fun listen() {
        drop()
        ready = false
        val r = runCatching { SpeechRecognizer.createSpeechRecognizer(act) }.getOrNull()
            ?: return if (hasPrompt) askPrompt() else listener.onProblem(R.string.composer_no_speech)
        recognizer = r
        listening = true
        quiet(true)
        r.setRecognitionListener(object : RecognitionListener {
            private fun live() = recognizer === r
            override fun onReadyForSpeech(params: Bundle?) { if (live()) { ready = true; listener.onListening() } }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { if (live()) listener.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(results: Bundle?) {
                if (live()) words(results)?.let { listener.onText(it, false) }
            }
            override fun onResults(results: Bundle?) {
                if (!live()) return
                finish()
                words(results)?.let { listener.onText(it, true) } ?: listener.onProblem(R.string.composer_not_heard)
            }
            override fun onError(error: Int) {
                if (!live()) return
                val started = ready
                finish()
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listener.onProblem(R.string.composer_not_heard)
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> listener.onProblem(R.string.composer_speech_offline)
                    else -> if (!started && hasPrompt) askPrompt() else listener.onProblem(R.string.composer_speech_failed)
                }
            }
        })
        runCatching { r.startListening(intent()) }.onFailure {
            finish()
            if (hasPrompt) askPrompt() else listener.onProblem(R.string.composer_speech_failed)
        }
    }

    private fun words(b: Bundle?) =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** The stream is silent while listening, so the microphone hears the viewer and not the streamer. */
    private fun quiet(on: Boolean) {
        if (on && volume < 0) {
            volume = act.player.volume
            act.player.volume = 0f
        } else if (!on && volume >= 0) {
            act.player.volume = volume
            volume = -1f
        }
    }

    private fun drop() {
        recognizer?.let { r -> recognizer = null; runCatching { r.cancel() }; runCatching { r.destroy() } }
    }

    private fun finish() {
        drop()
        listening = false
        quiet(false)
    }

    /** Stops listening and drops what was being said. */
    fun cancel() = finish()

    fun close() {
        finish()
        away = false
        permission.unregister()
        voicePrompt.unregister()
    }
}
