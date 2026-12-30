package fr.foulee.app

import android.content.Context
import fr.foulee.app.data.Db
import fr.foulee.app.data.Settings
import fr.foulee.app.sync.SyncEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SyncEngineTest {
    private lateinit var db: Db

    @Before fun preparer() {
        connecter(contexte)
        contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit().remove("stravaUrl").commit()
        FauxWeb.installer(::fauxGarmin)
        db = Db(contexte)
        db.clear()
    }

    @Test fun `synchro complete - succes, journal et historique`() {
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
        assertEquals(3, db.activityCount())
        assertEquals("success", db.runs().single().status)
        assertEquals(3, db.runs().single().newActivities)
        assertTrue(Settings(contexte).lastSuccessAt > 0)
        assertNull(SyncEngine.current)
        assertTrue(db.logs().any { it.msg.startsWith("fin : success") })
    }

    @Test fun `compte perdu - erreur, le verrou se libere`() {
        FauxWeb.installer { 403 to "" }
        assertEquals("error", SyncEngine.run(contexte, "today", "manual"))
        assertEquals(0L, Settings(contexte).lastSuccessAt)
        FauxWeb.installer(::fauxGarmin)
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
    }

    @Test fun `sante en panne seule - les activites restent`() {
        FauxWeb.installer { r -> if (r.url.path.endsWith("/activities/search/activities") || r.url.path.endsWith("socialProfile")) fauxGarmin(r) else 400 to "" }
        val statut = SyncEngine.run(contexte, "today", "manual")
        assertTrue(statut == "success" || statut == "partial")
        assertEquals(3, db.activityCount())
    }

    @Test fun `controle automatique sans nouveaute - pas de ligne dans l'historique`() {
        SyncEngine.run(contexte, "today", "manual")
        assertEquals("success", SyncEngine.run(contexte, "today", "auto"))
        assertEquals(1, db.runs().size)
    }

    @Test fun `une seule synchro a la fois`() {
        val dedans = CountDownLatch(1)
        val sortir = CountDownLatch(1)
        FauxWeb.installer { r ->
            if (r.url.path.endsWith("socialProfile")) {
                dedans.countDown()
                sortir.await(20, TimeUnit.SECONDS)
            }
            fauxGarmin(r)
        }
        var premier: String? = null
        val fil = thread { premier = SyncEngine.run(contexte, "today", "manual") }
        assertTrue(dedans.await(20, TimeUnit.SECONDS))
        assertNull(SyncEngine.run(contexte, "today", "manual"))
        assertNotNull(SyncEngine.current)
        sortir.countDown()
        fil.join(30_000)
        assertEquals("success", premier)
    }

    @Test fun `le verrou se libere si la preparation echoue`() {
        val schema = db.readableDatabase.rawQuery("SELECT sql FROM sqlite_master WHERE name = 'daily'", null).use {
            it.moveToFirst()
            it.getString(0)
        }
        db.writableDatabase.execSQL("DROP TABLE daily")
        assertThrows(Exception::class.java) { SyncEngine.run(contexte, "today", "manual") }
        db.writableDatabase.execSQL(schema)
        assertNotNull(SyncEngine.run(contexte, "today", "manual"))
    }

    private val strava = """{"activites":[{"stravaId":"55","sport":"Run","nom":"Footing","debut":"2026-11-12T06:00:00Z","debutLocal":"2026-11-12T07:00:00Z","dureeTotaleS":2400}],"sessionStrava":"connecte"}"""

    private fun avecStrava(serveur: (FauxWeb.Requete) -> Pair<Int, String>) {
        contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit().putString("stravaUrl", "http://strava.test").putString("stravaKey", "faux").commit()
        FauxWeb.installer { r -> if (r.url.host == "strava.test") serveur(r) else fauxGarmin(r) }
    }

    @Test fun `synchro complete avec le serveur Strava, delais bornes`() {
        avecStrava { 200 to strava }
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
        assertEquals(9001L, db.stravaActivities().single().garminId)
        assertNull(Settings(contexte).stravaStatus)
        val appel = FauxWeb.recues.first { it.url.host == "strava.test" }
        assertEquals(15_000 to 30_000, appel.delaiConnexion to appel.delaiLecture)
        assertTrue(FauxWeb.recues.all { it.delaiConnexion > 0 && it.delaiLecture > 0 })
    }

    @Test fun `serveur Strava en panne - la synchro Garmin reste reussie, la raison est gardee, le verrou libere`() {
        avecStrava { 500 to "" }
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
        assertEquals("Serveur Strava : HTTP 500.", Settings(contexte).stravaStatus)
        assertEquals(3, db.activityCount())
        assertNull(SyncEngine.current)
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
    }

    @Test fun `serveur Strava muet - delai depasse, puis la synchro repart`() {
        avecStrava { throw java.net.SocketTimeoutException("délai") }
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
        assertTrue(Settings(contexte).stravaStatus!!.contains("délai dépassé"))
        assertNull(SyncEngine.current)
    }

    @Test fun `une etape Garmin en panne donne partial et libere le verrou`() {
        FauxWeb.installer { r -> if (r.url.path.endsWith("/search/activities")) 400 to "" else fauxGarmin(r) }
        assertEquals("partial", SyncEngine.run(contexte, "today", "manual"))
        assertNull(SyncEngine.current)
        FauxWeb.installer(::fauxGarmin)
        assertEquals("success", SyncEngine.run(contexte, "today", "manual"))
    }
}
