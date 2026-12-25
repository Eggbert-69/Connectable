package com.eggbert.worldwideegg

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Reads an article out loud with the phone's own voice, a paragraph at a time. */
class ReadAloud(c: Context, private val parts: List<String>, rate: Float, private val onPart: (Int) -> Unit, private val onStop: (finished: Boolean) -> Unit, private val onFail: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var at = -1
    /** Goes up whenever the voice is interrupted, so a late "finished" from an old paragraph is ignored. */
    private var turn = 0
    var playing = false
        private set
    var rate = rate
        set(v) { field = v; tts.setSpeechRate(v); if (playing) play(at.coerceAtLeast(0)) }

    private val tts: TextToSpeech = TextToSpeech(c.applicationContext) { status -> main.post { begin(status) } }

    private fun begin(status: Int) {
        if (status != TextToSpeech.SUCCESS) { playing = false; onFail(); return }
        ready = true
        tts.setSpeechRate(rate)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { main.post { next(id) } }
            @Deprecated("Deprecated in Java") override fun onError(id: String) { main.post { next(id) } }
        })
        if (playing) play(at.coerceAtLeast(0))
    }

    private fun next(id: String) {
        if (!playing || id != "$turn") return
        if (at + 1 >= parts.size) { playing = false; at = -1; onStop(true) } else play(at + 1)
    }

    fun play(from: Int = at.coerceAtLeast(0)) {
        if (parts.isEmpty()) return
        playing = true; at = from.coerceIn(0, parts.size - 1); turn++
        onPart(at)
        // the engine refuses very long texts, so a giant paragraph is cut off at its limit
        if (ready) tts.speak(parts[at].take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, "$turn")
    }

    fun pause() { playing = false; turn++; if (ready) tts.stop(); onStop(false) }
    fun close() { playing = false; turn++; try { tts.stop(); tts.shutdown() } catch (_: Exception) { } }
}
