package sn.boye.djili

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// Écran principal de Djili.
// Conçu et développé par Abdoukhadre Boye
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var debug: TextView
    private var testTts: android.speech.tts.TextToSpeech? = null
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            debug.text = "Contrôle :\n• État : ${DjiliService.lastState.ifEmpty { "—" }}\n• Dernières phrases entendues :\n   ${DjiliService.lastHeard.ifEmpty { "—" }}"
            ui.postDelayed(this, 700)
        }
    }

    private val perms: Array<String>
        get() {
            val list = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS
            )
            if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
            return list.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#101820"))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 72, 48, 72)
        }
        scroll.addView(col)
        setContentView(scroll)

        fun text(s: String, size: Float = 16f, bold: Boolean = false, color: String = "#F3F6F9"): TextView {
            val t = TextView(this)
            t.text = s
            t.textSize = size
            t.setTextColor(Color.parseColor(color))
            if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
            t.setPadding(0, 14, 0, 14)
            col.addView(t)
            return t
        }

        fun button(s: String, color: String = "#2A3846", action: () -> Unit) {
            val b = Button(this)
            b.text = s
            b.isAllCaps = false
            b.textSize = 16f
            b.setTextColor(Color.WHITE)
            b.setBackgroundColor(Color.parseColor(color))
            b.setOnClickListener { action() }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 12, 0, 12)
            col.addView(b, lp)
        }

        text("Djili", 40f, true, "#FF6B4A")
        text("Wax « Djili », te wax li nga bëgg.\nDis « Djili », puis ta commande.")
        status = text("", 15f, false, "#8FD3FF")
        debug = text("", 15f, false, "#FFD166")

        text("Defal lii benn yoon rekk / À faire une seule fois :", 17f, true)
        button("1. Autorisations (micro, appels, contacts)") {
            requestPermissions(perms, 1)
        }
        button("2. Afficher par-dessus les autres applis") {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        button("3. Batterie : ne pas arrêter Djili") {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        text(" ", 8f)
        button("Tàmbali Djili  (Démarrer)", "#FF6B4A") { startDjili() }
        button("Tester la voix de Djili") {
            val t = testTts
            if (t == null) {
                testTts = android.speech.tts.TextToSpeech(this) { st ->
                    if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                        testTts?.language = java.util.Locale.FRENCH
                        testTts?.speak(DjiliService.REPLY, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "test")
                    } else {
                        Toast.makeText(this, "La voix ne marche pas : installe « Services vocaux Google »", Toast.LENGTH_LONG).show()
                    }
                }
            } else {
                t.speak(DjiliService.REPLY, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "test")
            }
        }
        button("Taxawal Djili  (Arrêter)") {
            stopService(Intent(this, DjiliService::class.java))
            refresh()
        }

        text("Li nga mëna wax / Ce que tu peux dire :", 17f, true)
        text(
            "• Djili, appelle Pa Assane\n" +
            "• Djili, woo Yaay\n" +
            "• Djili, appelle 77 123 45 67\n" +
            "• Djili, va sur WhatsApp  /  Djili, ubbi WhatsApp\n" +
            "• Djili, ouvre YouTube (ou n'importe quelle application)\n" +
            "• Djili, WhatsApp Pa Assane nanga def\n" +
            "• Djili, message à Yaay j'arrive\n" +
            "• Djili, cherche prix du riz\n" +
            "• Djili, quelle heure est-il\n" +
            "• Djili, taxawal  (Djili s'arrête)\n\n" +
            "Tu peux aussi dire « Djili » seul : il répond « Maa ngi lay dégg bu baax, Sopey Seydina Al Hassan Salam bi », puis tu donnes ta commande."
        )
        text("Conçu et développé par Abdoukhadre Boye", 13f, false, "#9FB0C0")
    }

    override fun onResume() {
        super.onResume()
        refresh()
        ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val missing = mutableListOf<String>()
        if (!granted(Manifest.permission.RECORD_AUDIO)) missing.add("micro")
        if (!granted(Manifest.permission.CALL_PHONE)) missing.add("appels")
        if (!granted(Manifest.permission.READ_CONTACTS)) missing.add("contacts")
        if (!Settings.canDrawOverlays(this)) missing.add("afficher par-dessus")
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) missing.add("batterie")

        val state = if (DjiliService.isRunning) "Djili dafay déglu (écoute) ✓" else "Djili taxaw na (arrêté)"
        status.text = if (missing.isEmpty()) state
        else "$state\nÀ autoriser encore : ${missing.joinToString(", ")}"
    }

    private fun startDjili() {
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            Toast.makeText(this, "Autorise d'abord le micro (bouton 1)", Toast.LENGTH_LONG).show()
            requestPermissions(perms, 1)
            return
        }
        startForegroundService(Intent(this, DjiliService::class.java))
        status.postDelayed({ refresh() }, 800)
    }
}
