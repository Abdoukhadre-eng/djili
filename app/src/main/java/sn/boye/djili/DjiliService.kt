package sn.boye.djili

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

// Service qui écoute tout le temps, hors ligne, et attend le mot « Djili ».
// Quand il l'entend, il ouvre l'écran d'écoute (ListenActivity).
// Conçu et développé par Abdoukhadre Boye
class DjiliService : Service() {

    companion object {
        @Volatile var isRunning = false
        @Volatile var lastHeard = ""
        @Volatile var lastState = ""
        @Volatile var instance: DjiliService? = null
        private const val CHANNEL = "djili"

        // Réponse quand on dit « Djili »
        const val REPLY = "Magui lay deg bou bakh, Sopey Seydina Al Hassan Salam bi"

        // Mots proches de « Djili » que le modèle français peut reconnaître
        private val WAKE_WORDS = listOf(
            "djili", "jili", "gili", "gilles", "gille", "gilet", "gilets", "jolie", "joli",
            "julie", "dili", "jilly", "gigi", "jeli", "chili"
        )
        private val GRAMMAR = "[" + (WAKE_WORDS + "[unk]").joinToString(",") { "\"$it\"" } + "]"
    }

    private lateinit var handler: Handler
    private var model: Model? = null
    private var speech: SpeechService? = null
    private var lastWake = 0L
    private val history = mutableListOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        handler = Handler(Looper.getMainLooper())
        startInForeground()
        instance = this
        isRunning = true
        lastState = "Chargement de l'oreille de Djili…"
        StorageService.unpack(this, "model-fr", "model",
            { m: Model ->
                model = m
                startWake()
            },
            { e: java.io.IOException ->
                lastState = "Erreur du modèle vocal : ${e.message}"
            })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        isRunning = false
        instance = null
        handler.removeCallbacksAndMessages(null)
        stopWake()
        try { model?.close() } catch (e: Exception) {}
        model = null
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

    // ---------- Oreille hors ligne ----------

    private fun startWake() {
        val m = model ?: return
        if (speech != null || !isRunning) return
        try {
            val rec = Recognizer(m, 16000.0f, GRAMMAR)
            speech = SpeechService(rec, 16000.0f)
            speech?.startListening(listener)
            lastState = "J'attends « Djili »"
        } catch (e: Exception) {
            lastState = "Erreur micro : ${e.message}"
            handler.postDelayed({ startWake() }, 3000)
        }
    }

    private fun stopWake() {
        try { speech?.stop() } catch (e: Exception) {}
        try { speech?.shutdown() } catch (e: Exception) {}
        speech = null
    }

    /** Appelé par l'écran d'écoute quand il a fini. */
    fun resumeWake() {
        handler.postDelayed({ startWake() }, 800)
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) { check(hypothesis, true) }
        override fun onResult(hypothesis: String?) { check(hypothesis, false) }
        override fun onFinalResult(hypothesis: String?) { check(hypothesis, false) }
        override fun onError(exception: Exception?) {
            lastState = "Erreur : ${exception?.message}"
            stopWake()
            handler.postDelayed({ startWake() }, 2000)
        }
        override fun onTimeout() {
            stopWake()
            handler.postDelayed({ startWake() }, 500)
        }
    }

    private fun check(json: String?, partial: Boolean) {
        if (json.isNullOrBlank()) return
        val text = try {
            val o = JSONObject(json)
            if (partial) o.optString("partial") else o.optString("text")
        } catch (e: Exception) { "" }
        val words = text.split(" ").filter { it.isNotBlank() && it != "[unk]" }
        if (words.isEmpty()) return

        if (!partial) {
            history.add(0, text)
            while (history.size > 5) history.removeAt(history.size - 1)
            lastHeard = history.joinToString("\n   ") { "« $it »" }
        }

        val now = System.currentTimeMillis()
        if (words.any { it in WAKE_WORDS } && now - lastWake > 4000) {
            lastWake = now
            lastState = "« Djili » entendu !"
            stopWake()
            val i = Intent(this, ListenActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(i)
            } catch (e: Exception) {
                lastState = "Impossible d'ouvrir l'écran (autorise « afficher par-dessus »)"
                resumeWake()
            }
        }
    }
}
