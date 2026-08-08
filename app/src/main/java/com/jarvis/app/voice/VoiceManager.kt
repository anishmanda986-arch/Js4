
package com.jarvis.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

enum class VoiceState { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

class VoiceManager(
    private val context: Context,
    private val onStateChanged: (VoiceState) -> Unit,
    private val onSpeechResult: (String) -> Unit,
    private val onError: (String) -> Unit
) : TextToSpeech.OnInitListener {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    fun isRecognitionAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening() {
        if (!isRecognitionAvailable()) {
            onError("Speech recognition service unavailable")
            onStateChanged(VoiceState.ERROR)
            return
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).also { r ->
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) { onStateChanged(VoiceState.LISTENING) }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() { onStateChanged(VoiceState.THINKING) }
                    override fun onError(e: Int) { onStateChanged(VoiceState.ERROR); onError("STT error: $e") }
                    override fun onResults(b: Bundle?) {
                        val list=b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (!list.isNullOrEmpty()) onSpeechResult(list[0]) else onStateChanged(VoiceState.IDLE)
                    }
                    override fun onPartialResults(b: Bundle?) {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                })
            }
        }
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }

    fun speak(text: String) {
        if (tts == null) tts = TextToSpeech(context, this)
        if (ttsReady) {
            speakNow(text)
        } else {
            // Engine is still initializing (async) — queue this utterance for onInit to flush.
            pendingSpeech = text
        }
    }

    private fun speakNow(text: String) {
        onStateChanged(VoiceState.SPEAKING)
        tts?.speak(text.take(4000), TextToSpeech.QUEUE_FLUSH, null, "JARVIS")
    }

    fun stop() {
        recognizer?.stopListening()
        tts?.stop()
        onStateChanged(VoiceState.IDLE)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (!ttsReady) {
            onError("TTS initialization failed")
            return
        }
        tts?.language = Locale.getDefault()
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { onStateChanged(VoiceState.IDLE) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { onStateChanged(VoiceState.ERROR) }
        })
        pendingSpeech?.let { speakNow(it); pendingSpeech = null }
    }

    fun destroy() {
        recognizer?.destroy()
        recognizer=null
        tts?.shutdown()
        tts=null
    }
}
