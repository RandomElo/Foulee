package fr.foulee.app

import android.content.ContentValues
import android.content.Context
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.DailyRow
import fr.foulee.app.data.Db
import fr.foulee.app.data.Secret
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.robolectric.RuntimeEnvironment

/** Les tests locaux sont lancés depuis android/app. */
val racine = File("../..")
fun fixture(chemin: String) = File(racine, chemin).readText()
fun partage(nom: String) = fixture("shared/fixtures/$nom")

val contexte: Context get() = RuntimeEnvironment.getApplication()

fun JSONArray.objets(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun JSONObject.dblOuNull(k: String): Double? = if (isNull(k)) null else getDouble(k)
fun JSONObject.strOuNull(k: String): String? = if (isNull(k)) null else getString(k)

/** Compare la partie attendue : nombres à 1e-9 près, clés du seul attendu (le reste est ignoré), null JSON = null. */
fun egal(obtenu: Any?, attendu: Any?, chemin: String = "$") {
    val o = if (obtenu === JSONObject.NULL) null else obtenu
    val a = if (attendu === JSONObject.NULL) null else attendu
    when (a) {
        null -> assertEquals(chemin, null, o)
        is JSONObject -> {
            val oo = o as? JSONObject ?: throw AssertionError("$chemin : objet attendu, obtenu $o")
            for (k in a.keys()) egal(oo.opt(k), a.get(k), "$chemin.$k")
        }
        is JSONArray -> {
            val oa = o as? JSONArray ?: throw AssertionError("$chemin : tableau attendu, obtenu $o")
            assertEquals("$chemin (longueur)", a.length(), oa.length())
            for (i in 0 until a.length()) egal(oa.get(i), a.get(i), "$chemin[$i]")
        }
        is Number -> {
            val n = (o as? Number)?.toDouble() ?: throw AssertionError("$chemin : $a attendu, obtenu $o")
            assertEquals(chemin, a.toDouble(), n, 1e-9 * maxOf(1.0, Math.abs(a.toDouble())))
        }
        else -> assertEquals(chemin, a, o)
    }
}

/** Construit du JSON en gardant les null (JSONObject.put(k, null) les retire). */
fun obj(vararg paires: Pair<String, Any?>) = JSONObject().apply { paires.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
fun tab(l: Iterable<Any?>) = JSONArray().apply { l.forEach { put(it ?: JSONObject.NULL) } }

/**
 * Faux web pour tout ce qui passe par HttpURLConnection (Garmin en https compris), sans toucher au code de l'appli.
 * La fabrique de java.net ne se pose qu'une fois par processus : une seule instance, dont les routes changent d'un test à l'autre.
 */
object FauxWeb {
    class Requete(val methode: String, val url: URL, val entetes: Map<String, String>, val corps: String, val delaiConnexion: Int, val delaiLecture: Int)

    val recues = java.util.concurrent.CopyOnWriteArrayList<Requete>()

    @Volatile var repondre: (Requete) -> Pair<Int, String> = { 404 to "" }
    private var posee = false

    @Synchronized
    fun installer(reponses: (Requete) -> Pair<Int, String>) {
        recues.clear()
        repondre = reponses
        if (!posee) {
            URL.setURLStreamHandlerFactory(
                URLStreamHandlerFactory { protocole ->
                    if (protocole != "http" && protocole != "https") {
                        null
                    } else {
                        object : URLStreamHandler() {
                            override fun openConnection(url: URL): URLConnection = Connexion(url)
                        }
                    }
                }
            )
            posee = true
        }
    }

    private class Connexion(url: URL) : HttpURLConnection(url) {
        private val corps = ByteArrayOutputStream()
        private val entetes = linkedMapOf<String, String>()
        private var reponse: Pair<Int, String>? = null

        private fun lire(): Pair<Int, String> = reponse ?: Requete(requestMethod, url, entetes, corps.toString("UTF-8"), connectTimeout, readTimeout).let { r ->
            recues += r
            repondre(r).also { reponse = it }
        }

        override fun setRequestProperty(key: String, value: String) {
            entetes[key] = value
        }
        override fun getOutputStream(): OutputStream = corps
        override fun getResponseCode(): Int = lire().first
        override fun getInputStream(): InputStream = ByteArrayInputStream(lire().second.toByteArray())
        override fun getErrorStream(): InputStream = ByteArrayInputStream(lire().second.toByteArray())
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }
}

/** Sans Keystore en local : une clé AES du test à la place. */
fun cleDeTest() {
    val cle = javax.crypto.spec.SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    Secret.keySource = { cle }
}

/** Connecte un compte inventé : jetons chiffrés avec la clé du test, expiration lointaine pour ne jamais les renouveler. */
fun connecter(contexte: Context) {
    cleDeTest()
    contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit()
        .putString("oauth1Token", Secret.encrypt("faux-jeton")).putString("oauth1Secret", Secret.encrypt("faux-secret")).putString("accessToken", Secret.encrypt("faux-acces"))
        .putLong("accessExpiresAt", 9_999_999_999L).putString("displayName", "test-user").putFloat("ref_vma", 0f).commit()
}

/** Réponses Garmin tirées de shared/fixtures/garmin.json. */
fun fauxGarmin(r: FauxWeb.Requete): Pair<Int, String> {
    val f = JSONObject(partage("garmin.json"))
    val p = r.url.path
    val jour = f.getJSONObject("day")
    return when {
        p.endsWith("/socialProfile") -> 200 to """{"displayName":"test-user","fullName":"Testeur Inventé"}"""
        p.endsWith("/activities/count") -> 200 to """{"totalCount":3}"""
        p.endsWith("/search/activities") -> 200 to JSONObject().put("items", f.getJSONArray("activities")).getJSONArray("items").toString()
        p.endsWith("/splits") -> 200 to f.getJSONObject("splits").toString()
        p.endsWith("/details") -> 200 to """{"metricDescriptors":[{"key":"sumDistance","metricsIndex":0},{"key":"sumDuration","metricsIndex":1},{"key":"directHeartRate","metricsIndex":2}],"activityDetailMetrics":[{"metrics":[0,0,120]},{"metrics":[1000,240,155]}],"geoPolylineDTO":{"polyline":[{"lat":48.1,"lon":2.1},{"lat":48.2}]}}"""
        p.contains("/usersummary/") -> 200 to jour.getJSONObject("summary").toString()
        p.contains("/dailySleepData") -> 200 to jour.getJSONObject("sleep").toString()
        p.contains("/hrv-service/") -> 200 to jour.getJSONObject("hrv").toString()
        else -> 200 to "{}"
    }
}

fun activite(id: Long, debut: String = "2026-11-10 07:00:00", type: String = "running", distance: Double? = 10000.0, duree: Double? = 3000.0, fc: Double? = 150.0) =
    ActivityRow(id, debut, type, distance, duree, 3.3, fc, 180.0, null, "Sortie $id", null)

/** Une base neuve qui contient exactement le jeu, labels Strava compris. */
fun baseAvec(activites: List<ActivityRow>, jours: List<DailyRow> = emptyList()): Db {
    val db = Db(contexte)
    db.clear()
    db.writableDatabase.beginTransaction()
    for (a in activites) {
        db.upsert(a)
        db.writableDatabase.update(
            "activities",
            ContentValues().apply {
                put("interval_title", a.intervalTitle)
                put("manual_category", a.manualCategory)
                put("trimp", a.trimp)
            },
            "id = ?",
            arrayOf(a.id.toString())
        )
        a.strava?.let {
            db.upsertStrava(listOf(it))
            db.setStravaMatch(it.id, a.id)
        }
    }
    jours.forEach { db.upsert(it) }
    db.writableDatabase.setTransactionSuccessful()
    db.writableDatabase.endTransaction()
    return db
}

fun ligneJson(o: JSONObject) = ActivityRow(
    o.getLong("id"), o.getString("startLocal"), o.getString("type"), o.dblOuNull("distance"), o.dblOuNull("duration"), o.dblOuNull("averageSpeed"),
    o.dblOuNull("averageHr"), o.dblOuNull("maxHr"), o.dblOuNull("trainingLoad"), o.getString("name"), o.dblOuNull("elevation"),
    intervalTitle = o.strOuNull("intervalTitle"), manualCategory = o.strOuNull("manualCategory"), trimp = o.dblOuNull("trimp"), aerobicTe = o.dblOuNull("aerobicTe")
)

fun jourJson(o: JSONObject) = DailyRow(
    o.getString("date"),
    o.dblOuNull("restingHr"),
    o.dblOuNull("avgStress"),
    o.dblOuNull("bodyBatteryHigh"),
    o.dblOuNull("sleepSeconds"),
    o.dblOuNull("sleepScore"),
    o.dblOuNull("hrvNight"),
    o.dblOuNull("steps")
)
