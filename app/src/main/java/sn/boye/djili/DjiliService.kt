package sn.boye.djili

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

// Service qui écoute tout le temps et attend le mot « Djili ».
// Conçu et développé par Abdoukhadre Boye
class DjiliService : Service(), TextToSpeech.OnInitListener {

    companion object {
        @Volatile
        var isRunning = false
        @Volatile var lastHeard = ""
        @Volatile var lastState = ""
        @Volatile var cycles = 0
        private const val CHANNEL = "djili"
        // Réponse quand on dit seulement « Djili »
        const val REPLY = "Magui lay deg bou bakh, Sopey Seydina Al Hassan Salam bi"
    }

    private lateinit var handler: Handler
    private lateinit var beepHandler: Handler
    private lateinit var audio: AudioManager
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var running = false
    private var armedUntil = 0L
    private val history = mutableListOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        handler = Handler(Looper.getMainLooper())
        beepHandler = Handler(Looper.getMainLooper())
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        startInForeground()
        unmute() // au cas où l'ancienne version a coupé le son
        tts = TextToSpeech(this, this)
        lastState = if (SpeechRecognizer.isRecognitionAvailable(this)) "Démarrage…"
            else "ERREUR : pas de reconnaissance vocale sur ce téléphone (installe ou mets à jour l'application Google)"
        running = true
        isRunning = true
        again(600)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            val r = tts?.setLanguage(Locale.FRENCH) ?: TextToSpeech.LANG_NOT_SUPPORTED
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts?.language = Locale.getDefault()
        } else {
            lastState = "Attention : la voix (synthèse vocale) ne marche pas"
        }
    }

    override fun onDestroy() {
        running = false
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        beepHandler.removeCallbacksAndMessages(null)
        unmute()
        try { recognizer?.destroy() } catch (e: Exception) {}
        recognizer = null
        try { tts?.shutdown() } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Djili", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Djili dafay déglu")
            .setContentText("Wax « Djili » — Dis « Djili »")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, n)
        }
    }

    // ---------- Écoute en boucle ----------

    private fun listen() {
        if (!running) return
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(listener)
            }
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            resetRecognizer()
            again(1500)
        }
    }

    // Coupe le petit « bip » du micro pendant un court instant
    private fun muteBeep() {
        try {
            if (audio.isMusicActive) return
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            beepHandler.removeCallbacksAndMessages(null)
            beepHandler.postDelayed({ unmute() }, 700)
        } catch (e: Exception) {}
    }

    private fun unmute() {
        try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) {}
    }

    private fun resetRecognizer() {
        try { recognizer?.destroy() } catch (e: Exception) {}
        recognizer = null
    }

    private fun again(delay: Long) {
        if (!running) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ listen() }, delay)
        // Si Google reste bloqué sans réponse, on relance
        handler.postDelayed({
            lastState = "Relance (bloqué)"
            resetRecognizer()
            again(500)
        }, delay + 15000)
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
            val heard = list.firstOrNull() ?: "(rien)"
            history.add(0, heard)
            while (history.size > 5) history.removeAt(history.size - 1)
            lastHeard = history.joinToString("\n   ") { "« $it »" }
            handle(list)
        }

        override fun onError(error: Int) {
            lastState = "Erreur " + errorName(error)
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stopSelf(); return }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> resetRecognizer()
            }
            val delay = when (error) {
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> 3000L
                else -> 300L
            }
            again(delay)
        }

        override fun onReadyForSpeech(params: Bundle?) { cycles++; lastState = "J'écoute (tour $cycles)" }
        override fun onBeginningOfSpeech() { lastState = "J'entends quelqu'un…" }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun errorName(e: Int): String = when (e) {
        SpeechRecognizer.ERROR_NO_MATCH -> "7 : rien compris"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "6 : silence"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "$e : pas d'Internet"
        SpeechRecognizer.ERROR_AUDIO -> "3 : micro bloqué"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "9 : micro non autorisé"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "8 : occupé"
        SpeechRecognizer.ERROR_CLIENT -> "5 : client"
        SpeechRecognizer.ERROR_SERVER -> "4 : serveur Google"
        else -> "$e"
    }

    private fun handle(list: List<String>) {
        var command: String? = null
        for (s in list) {
            val after = Commands.afterWake(s)
            if (after != null) { command = after; break }
        }
        val now = System.currentTimeMillis()

        if (command == null) {
            if (now < armedUntil && list.isNotEmpty()) {
                armedUntil = 0
                execute(list[0])
            } else {
                again(200)
            }
            return
        }
        if (command.isBlank()) {
            armedUntil = now + 10000
            say(REPLY)
            return
        }
        armedUntil = 0
        execute(command)
    }

    private fun execute(text: String) {
        val reply = try {
            Commands.run(this, text)
        } catch (e: Exception) {
            "Am na jafe-jafe"
        }
        say(reply)
    }

    // Parle, puis recommence à écouter quand la phrase est finie
    private fun say(s: String) {
        try {
            unmute()
            val p = Bundle()
            p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f)
            val r = tts?.speak(s, TextToSpeech.QUEUE_FLUSH, p, "djili")
            if (r != TextToSpeech.SUCCESS) lastState = "Attention : la voix n'a pas pu parler"
        } catch (e: Exception) {}
        again(700L + s.length * 75L)
    }
}
