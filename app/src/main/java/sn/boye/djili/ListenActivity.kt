package sn.boye.djili

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

// Écran qui s'ouvre quand on dit « Djili » : il répond, écoute la commande et l'exécute.
// Conçu et développé par Abdoukhadre Boye
class ListenActivity : Activity(), TextToSpeech.OnInitListener {

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null
    private lateinit var label: TextView
    private lateinit var heard: TextView
    private var tries = 0
    private var listening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#101820"))
            setPadding(48, 48, 48, 48)
        }
        val title = TextView(this).apply {
            text = "Djili"
            textSize = 48f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF6B4A"))
            gravity = Gravity.CENTER
        }
        label = TextView(this).apply {
            text = "Maa ngi lay dégg…"
            textSize = 22f
            setTextColor(Color.parseColor("#8FD3FF"))
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 16)
        }
        heard = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        col.addView(title)
        col.addView(label)
        col.addView(heard)
        setContentView(col)

        tts = TextToSpeech(this, this)
        // Sécurité : on ferme toujours au bout de 30 secondes
        handler.postDelayed({ finish() }, 30000)
    }

    override fun onInit(status: Int) {
        val t = tts
        if (status != TextToSpeech.SUCCESS || t == null) {
            listen()
            return
        }
        val r = t.setLanguage(Locale.FRENCH)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.language = Locale.getDefault()
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { runOnUiThread { afterSpeak(utteranceId) } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { runOnUiThread { afterSpeak(utteranceId) } }
        })
        say(DjiliService.REPLY, "hello")
    }

    private fun say(s: String, id: String) {
        val r = tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, id)
        if (r != TextToSpeech.SUCCESS) afterSpeak(id)
    }

    private fun afterSpeak(id: String?) {
        if (id == "hello") listen() else handler.postDelayed({ finish() }, 400)
    }

    private fun listen() {
        if (listening) return
        listening = true
        label.text = "Wax… (Parle…)"
        try { recognizer?.destroy() } catch (e: Exception) {}
        recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                listening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) retry() else execute(text)
            }
            override fun onError(error: Int) {
                listening = false
                retry()
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { label.text = "…" }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            listening = false
            retry()
        }
    }

    private fun retry() {
        tries++
        if (tries < 2) handler.postDelayed({ listen() }, 300)
        else {
            label.text = "Dégguma"
            say("Dégguma", "end")
        }
    }

    private fun execute(text: String) {
        val cmd = Commands.afterWake(text) ?: text
        heard.text = "« $cmd »"
        DjiliService.lastHeard = "Commande : « $cmd »"
        val reply = try { Commands.run(this, cmd) } catch (e: Exception) { "Am na jafe-jafe" }
        label.text = reply
        say(reply, "end")
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.destroy() } catch (e: Exception) {}
        try { tts?.shutdown() } catch (e: Exception) {}
        DjiliService.instance?.resumeWake()
        super.onDestroy()
    }
}
