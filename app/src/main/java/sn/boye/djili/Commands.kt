package sn.boye.djili

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import java.text.Normalizer
import java.util.Calendar

// Comprend les commandes (français et wolof) et les exécute.
// Conçu et développé par Abdoukhadre Boye
object Commands {

    // Façons dont Google peut écrire « Djili »
    private val WAKE = setOf(
        "djili", "djily", "djilli", "djilly", "jili", "jily", "jilli", "jilly",
        "gili", "gilly", "gilli", "dili", "dilly", "djeli", "jeli", "djiri", "gilles"
    )

    private val CALL = setOf("appelle", "appeler", "appel", "appele", "appeller", "appel", "telephone", "telephoner", "compose", "woo", "wool", "wooal", "wootal", "wo", "wolal")
    private val OPEN = setOf("ouvre", "ouvrir", "ouvert", "lance", "lancer", "demarre", "ubbi", "ubbil", "ubil", "ubi")
    private val GO = setOf("va", "vas", "allez", "aller", "ale", "dem", "demal")
    private val GO_PREP = setOf("sur", "dans", "a", "ci", "sa")
    private val SEND = setOf("envoie", "envoyer", "ecris", "ecrire", "yonnee", "yonne", "yonnel", "yonneel", "bind", "bindal")
    private val MSG = setOf("message", "messages", "sms", "texto", "bataaxal")
    private val SEARCH = setOf("cherche", "recherche", "chercher", "wut", "wutal", "seet", "google")
    private val STOP = setOf("taxawal", "taxaw", "arrete", "arreter", "stop", "dors", "nelawal")
    private val FILLER = setOf("stp", "svp", "silteplait", "sil", "te", "plait", "jarama", "bu", "la", "neexee")
    private val LINK = setOf("moi", "ma", "a", "au", "aux", "pour", "le", "la", "les", "l", "un", "une", "de", "ci")
    private val BODY_START = setOf("que", "pour", "dire", "lui", "dis", "ne", "ko", "wax", "bataaxal", "message", "sms", "nga")

    // ---------- Outils de texte ----------

    fun norm(s: String): String {
        val noAccents = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return noAccents.replace(Regex("[^a-z0-9+ ]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private data class Tok(val raw: String, val n: String)

    private fun tokens(raw: String): List<Tok> =
        raw.replace('-', ' ').trim().split(Regex("\\s+"))
            .map { Tok(it, norm(it).replace(" ", "")) }
            .filter { it.n.isNotEmpty() }

    private fun rawOf(t: List<Tok>) = t.joinToString(" ") { it.raw }.trim().trim(',', '.', ':')

    private fun dropWhileIn(t: List<Tok>, set: Set<String>): List<Tok> = t.dropWhile { it.n in set }

    /** Renvoie ce qui est dit après « Djili », ou null si « Djili » n'est pas dit. */
    fun afterWake(raw: String): String? {
        val t = tokens(raw)
        for (i in t.indices) {
            if (isWake(t[i].n)) return rawOf(t.drop(i + 1))
            if (i + 1 < t.size && isWake(t[i].n + t[i + 1].n)) return rawOf(t.drop(i + 2))
        }
        return null
    }

    // Simplifie la prononciation : dj→j, g(i/e)→j, y→i, ll→l, h muet…
    private fun sound(w: String): String = w
        .replace("dj", "j").replace("dz", "j").replace("gi", "ji").replace("ge", "je")
        .replace("y", "i").replace("ll", "l").replace("h", "").replace("ee", "i")
        .replace("e", "i").replace("s", "").replace("t", "").replace("x", "")

    private fun isWake(w: String): Boolean {
        if (w in WAKE) return true
        if (w.length < 3 || w.length > 8) return false
        val s = sound(w)
        return s == "jili" || s == "jli" || (s.startsWith("j") && dist(s, "jili") <= 1) || dist(s, "jili") == 0
    }

    private fun dist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val c = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c)
        }
        return d[a.length][b.length]
    }

    // ---------- Contacts ----------

    private data class Contact(val name: String, val number: String, val n: String)

    private var cache: List<Contact> = emptyList()
    private var cacheTime = 0L

    private fun contacts(ctx: Context): List<Contact> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val now = System.currentTimeMillis()
        if (now - cacheTime < 60_000 && cache.isNotEmpty()) return cache
        val out = LinkedHashMap<String, Contact>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                val n = norm(name)
                if (n.isNotEmpty() && !out.containsKey(n)) out[n] = Contact(name, num, n)
            }
        }
        cache = out.values.toList()
        cacheTime = now
        return cache
    }

    private data class Target(val name: String, val number: String, val used: Int)

    /** Trouve un numéro ou un contact au début de la liste de mots. */
    private fun findTarget(ctx: Context, t: List<Tok>, wholeIsName: Boolean): Target? {
        if (t.isEmpty()) return null

        // 1. Un numéro dicté : « 77 123 45 67 »
        var k = 0
        val digits = StringBuilder()
        while (k < t.size && t[k].n.matches(Regex("\\+?[0-9]+"))) { digits.append(t[k].n); k++ }
        if (digits.toString().replace(Regex("[^0-9]"), "").length >= 7) return Target(digits.toString(), digits.toString(), k)

        // 2. Un contact du téléphone
        val list = contacts(ctx)
        if (list.isEmpty()) return null
        val maxK = if (wholeIsName) t.size else minOf(4, t.size)

        for (len in maxK downTo 1) {
            val q = t.take(len).joinToString(" ") { it.n }
            list.firstOrNull { it.n == q }?.let { return Target(it.name, it.number, len) }
        }
        for (len in maxK downTo 1) {
            val q = t.take(len).joinToString(" ") { it.n }
            if (q.length < 3) continue
            list.filter { it.n.startsWith("$q ") || it.n.contains(" $q") || it.n.startsWith(q) }
                .minByOrNull { it.n.length }
                ?.let { return Target(it.name, it.number, len) }
        }
        // 3. Plus souple : tous les mots du contact sont dans la phrase
        if (wholeIsName) {
            val words = t.map { it.n }.toSet()
            list.filter { c -> c.n.split(" ").count { it in words } >= 1 }
                .maxByOrNull { c -> c.n.split(" ").count { it in words } * 10 - c.n.length / 10 }
                ?.let { return Target(it.name, it.number, t.size) }
        }
        return null
    }

    private fun intl(num: String): String {
        var d = num.replace(Regex("[^0-9]"), "")
        if (d.startsWith("00")) d = d.substring(2)
        if (d.length == 9 && (d.startsWith("7") || d.startsWith("3"))) d = "221$d"
        return d
    }

    private fun cleanBody(t: List<Tok>): String = rawOf(dropWhileIn(t, BODY_START))

    // ---------- Lancer des choses ----------

    private fun launch(ctx: Context, i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    private fun call(ctx: Context, target: Target): String {
        val number = target.number.replace(Regex("[^0-9+]"), "")
        val canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val action = if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        launch(ctx, Intent(action, Uri.parse("tel:$number")))
        return "Maa ngi woo ${target.name}"
    }

    private val APP_ALIASES = mapOf(
        "whatsapp" to "com.whatsapp", "watsap" to "com.whatsapp", "whatsap" to "com.whatsapp",
        "watsapp" to "com.whatsapp", "whats app" to "com.whatsapp", "wotsap" to "com.whatsapp",
        "youtube" to "com.google.android.youtube", "you tube" to "com.google.android.youtube",
        "facebook" to "com.facebook.katana", "tiktok" to "com.zhiliaoapp.musically", "tik tok" to "com.zhiliaoapp.musically",
        "gmail" to "com.google.android.gm", "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps", "chrome" to "com.android.chrome",
        "instagram" to "com.instagram.android", "telegram" to "org.telegram.messenger",
        "wave" to "com.wave.personal", "orange money" to "com.orange.orangemoneyafrique"
    )

    private fun openApp(ctx: Context, nameRaw: String): String {
        val name = norm(nameRaw).removePrefix("l application ").removePrefix("application ").removePrefix("appli ").trim()
        if (name.isEmpty()) return "Ubbi lan ?"

        when {
            name.contains("message") || name == "sms" ->
                if (launch(ctx, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING))) return "Maa ngi ubbi messages"
            name.contains("photo") || name.contains("camera") ->
                if (launch(ctx, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) return "Maa ngi ubbi appareil photo"
            name.contains("parametre") || name.contains("reglage") ->
                if (launch(ctx, Intent(Settings.ACTION_SETTINGS))) return "Maa ngi ubbi paramètres"
            name.contains("contact") ->
                if (launch(ctx, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS))) return "Maa ngi ubbi contacts"
        }

        val pm = ctx.packageManager
        APP_ALIASES[name]?.let { pkg ->
            pm.getLaunchIntentForPackage(pkg)?.let { if (launch(ctx, it)) return "Maa ngi ubbi $name" }
        }

        // Cherche parmi toutes les applications installées
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0)
        val compact = name.replace(" ", "")
        val best = apps.map { it to norm(it.loadLabel(pm).toString()) }
            .filter { (_, label) -> label == name || label.replace(" ", "") == compact || label.contains(name) || (compact.length >= 4 && label.replace(" ", "").contains(compact)) }
            .minByOrNull { (_, label) -> label.length }
        if (best != null) {
            val pkg = best.first.activityInfo.packageName
            pm.getLaunchIntentForPackage(pkg)?.let { if (launch(ctx, it)) return "Maa ngi ubbi ${best.second}" }
        }
        return "Gisuma $name"
    }

    private fun whatsapp(ctx: Context, t: List<Tok>): String {
        val rest = dropWhileIn(t, LINK)
        val target = findTarget(ctx, rest, false) ?: return "Gisuma nit kooku"
        val body = cleanBody(rest.drop(target.used))
        var url = "https://wa.me/${intl(target.number)}"
        if (body.isNotEmpty()) url += "?text=" + Uri.encode(body)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.whatsapp")
        if (!launch(ctx, i)) launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        return "WhatsApp ${target.name}"
    }

    private fun sms(ctx: Context, t: List<Tok>): String {
        val rest = dropWhileIn(t, LINK + MSG)
        val target = findTarget(ctx, rest, false) ?: return "Gisuma nit kooku"
        val body = cleanBody(rest.drop(target.used))
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + target.number.replace(Regex("[^0-9+]"), "")))
        if (body.isNotEmpty()) i.putExtra("sms_body", body)
        launch(ctx, i)
        return "Bataaxal ${target.name}"
    }

    // ---------- Point d'entrée ----------

    fun run(ctx: Context, raw: String): String {
        val t = dropWhileIn(tokens(raw), FILLER)
        if (t.isEmpty()) return "Waaw ?"
        val first = t[0].n
        val second = t.getOrNull(1)?.n ?: ""
        val all = t.map { it.n }

        // Arrêter Djili
        if (first in STOP && (t.size == 1 || second in setOf("toi", "djili", "jili"))) {
            (ctx as? Service)?.stopSelf()
            return "Ba beneen yoon"
        }

        // Heure
        if ((first == "quelle" && second == "heure") || (first == "ban" && second == "waxtu") || first == "heure") {
            val c = Calendar.getInstance()
            return "${c.get(Calendar.HOUR_OF_DAY)} heures ${c.get(Calendar.MINUTE)}"
        }

        // Appeler
        if (first in CALL) {
            val rest = dropWhileIn(t.drop(1), LINK)
            if (rest.isEmpty()) return "Woo kan ?"
            val target = findTarget(ctx, rest, true) ?: return "Gisuma ${rawOf(rest)} ci sa contacts"
            return call(ctx, target)
        }

        // « va sur WhatsApp », « dem ci WhatsApp »
        if (first in GO && second in GO_PREP) return openApp(ctx, rawOf(t.drop(2)))

        // « ouvre WhatsApp », « ubbi WhatsApp »
        if (first in OPEN) return openApp(ctx, rawOf(dropWhileIn(t.drop(1), LINK)))

        // Message WhatsApp : « WhatsApp Pa Assane nanga def », « envoie un WhatsApp à ... »
        val wa = all.indexOf("whatsapp")
        if (wa == 0 && t.size > 1) return whatsapp(ctx, t.drop(1))
        if (wa in 1..3 && (first in SEND || first in MSG)) return whatsapp(ctx, t.drop(wa + 1))

        // SMS : « message à Yaay ... », « yónnee Yaay bataaxal ... »
        if (first in MSG || first in SEND) return sms(ctx, t.drop(1))

        // Recherche
        if (first in SEARCH) {
            val q = rawOf(t.drop(1))
            launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
            return "Maa ngi wut $q"
        }

        // YouTube : « YouTube Seydina Al Hassan Salam »
        if (first == "youtube" && t.size > 1) {
            val q = rawOf(t.drop(1))
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
            if (!launch(ctx, Intent(i).setPackage("com.google.android.youtube"))) launch(ctx, i)
            return "Maa ngi wut ci YouTube"
        }

        // Juste le nom d'une application : « WhatsApp »
        if (t.size <= 2) {
            val r = openApp(ctx, rawOf(t))
            if (!r.startsWith("Gisuma")) return r
        }

        return "Dégguma li nga wax"
    }
}
