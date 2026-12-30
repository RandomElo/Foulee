package fr.foulee.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Db
import fr.foulee.app.data.Run
import fr.foulee.app.data.Secret
import fr.foulee.app.data.Settings
import fr.foulee.app.domain.Categories
import fr.foulee.app.sync.StravaActivity
import fr.foulee.app.sync.StravaCheck
import fr.foulee.app.sync.StravaError
import fr.foulee.app.sync.StravaSync

/** Appariement (mêmes cas que strava.partage.test.ts), lecture du serveur maison et vérification des labels, sur un faux serveur. */
@RunWith(RobolectricTestRunner::class)
class StravaMatchTest {
    private lateinit var db: Db
    private lateinit var settings: Settings

    @Before fun preparer() {
        contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit().clear().commit()
        db = Db(contexte); db.clear()
        settings = Settings(contexte)
    }

    private fun jouer(c: JSONObject): String? {
        db.clear()
        val s = c.getJSONArray("seance")
        db.upsert(activite(1, s.getString(0), duree = s.getDouble(1)))
        val l = c.getJSONArray("strava")
        db.upsertStrava((0 until l.length()).map { l.getJSONArray(it) }.map { StravaActivity(it.getString(0), "Run", "x", "", emptyList(), it.getString(1).replace('T', ' '), it.getDouble(2), null, null, null, null) })
        StravaSync.match(db)
        return db.stravaActivities().firstOrNull { it.garminId == 1L }?.id
    }

    @Test fun `cas partages`() {
        val f = JSONObject(partage("strava-match.json"))
        for (c in f.getJSONArray("commun").objets()) assertEquals(c.getString("name"), c.strOuNull("match"), jouer(c))
        for (c in f.getJSONArray("divergences").objets()) assertEquals("règle du téléphone : ${c.getString("name")}", c.strOuNull("kotlin"), jouer(c))
    }

    @Test fun `deux seances Garmin trop proches - rien n'est devine`() {
        db.upsert(activite(1, "2026-11-10 07:00:10")); db.upsert(activite(2, "2026-11-10 06:59:50"))
        db.upsertStrava(listOf(StravaActivity("1", "Run", "x", "", emptyList(), "2026-11-10 07:00:00", 3000.0, null, null, null, null)))
        StravaSync.match(db)
        assertNull(db.stravaActivities().single().garminId)
    }

    @Test fun `deux sorties Strava pour une seance - la plus tot l'emporte`() {
        val c = JSONObject("""{"seance":["2026-11-10 07:00:00",3600],"strava":[["1","2026-11-10T07:00:05",3600],["2","2026-11-10T06:59:30",3600]]}""")
        assertEquals("2", jouer(c))
    }

    @Test fun `adresse normalisee`() {
        assertEquals("https://strava.test", StravaSync.normalize(" strava.test/ "))
        assertEquals("https://strava.home", StravaSync.normalize("http://strava.home"))
        assertEquals("https://strava.test", StravaSync.normalize("https://strava.test"))
        assertNull(StravaSync.normalize("  ")); assertNull(StravaSync.normalize(null))
    }

    private val reponse = """{"activites":[{"stravaId":"55","sport":"Run","nom":"Footing","description":null,"labels":["Race"],"debut":"2026-11-10T06:00:00Z","debutLocal":"2026-11-10T07:00:00Z","dureeTotaleS":3000},{"sport":"Run"}],"suivant":"curseur-2","sessionStrava":"connecte"}"""

    private fun serveur(corps: String = reponse, code: Int = 200) {
        settings.stravaUrl = "strava.test"
        cleDeTest()
        contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit().putString("stravaKey", Secret.encrypt("faux")).commit()
        FauxWeb.installer { code to corps }
    }

    @Test fun `lecture du serveur - rangement, appariement, curseur`() {
        serveur()
        db.upsert(activite(1, "2026-11-10 07:00:00"))
        val r = StravaSync.run(settings, db)
        assertEquals(1, r.count); assertNull(r.warning)
        assertEquals(1L, db.stravaActivities().single().garminId)
        assertEquals("2026-11-10 07:00:00", db.stravaActivities().single().startLocal)
        assertEquals("curseur-2", settings.stravaCursor)
        assertEquals("Bearer faux", FauxWeb.recues.single().entetes["Authorization"])
        StravaSync.run(settings, db)
        assertTrue(FauxWeb.recues.last().url.query.contains("depuis=curseur-2"))
    }

    @Test fun `messages d'erreur du serveur`() {
        for ((code, mot) in listOf(401 to "Clé refusée", 503 to "session Strava", 500 to "HTTP 500")) {
            serveur("", code)
            val e = assertThrows(StravaError::class.java) { StravaSync.run(settings, db) }
            assertTrue(e.message, e.message!!.contains(mot))
        }
        serveur("pas du json")
        assertThrows(StravaError::class.java) { StravaSync.run(settings, db) }
        assertNull(settings.stravaCursor)
    }

    @Test fun `verification des labels - apercu, ecriture et memoire`() {
        serveur("""{"simulation":false,"resultats":[{"statut":"ecrit","labelsAvant":[],"labelsApres":["Workout"]}]}""")
        val a = ActivityRow(1, "2026-11-10 07:00:00", "running", 10000.0, 3000.0, null, null, null, null, "x", null, intervalTitle = "6 × 1000 m")
        val items = StravaCheck.candidates(db, listOf(a), true)
        assertEquals("fractionne", items.single().category)
        egal(items.single().json, JSONObject("""{"categorie":"fractionne","choix":"auto","debutLocal":"2026-11-10T07:00:00","dureeTotaleS":3000}"""))
        StravaCheck.run(settings, db, items)
        assertTrue(db.stravaSent().isEmpty())
        val rapport = StravaCheck.run(settings, db, items, apply = true)
        assertFalse(rapport.simulation); assertEquals("ecrit", rapport.results.single().status)
        assertTrue(StravaCheck.candidates(db, listOf(a), true).isEmpty())
    }

    @Test fun `un serveur en simulation ne marque rien comme envoye`() {
        serveur("""{"resultats":[{"statut":"ecrit"}]}""")
        val items = StravaCheck.candidates(db, listOf(activite(1)), true)
        assertTrue(StravaCheck.run(settings, db, items, apply = true).simulation)
        assertTrue(db.stravaSent().isEmpty())
    }

    @Test fun `labels et noms du contrat`() {
        assertEquals(listOf("competition", "fractionne", "sortie_longue", "footing", "musculation", "autre"), Categories.all.map(StravaCheck::contractName))
        assertEquals(listOf(listOf("Race"), listOf("Workout"), listOf("LongRun"), emptyList(), emptyList(), emptyList()), Categories.all.map(StravaCheck::labelsOf))
        assertEquals(listOf("Race"), StravaSync.single(listOf("LongRun", "Workout", "Race")))
        assertEquals(listOf("autre"), StravaSync.single(listOf("autre", "x")))
        assertEquals("strength_training", StravaSync.garminType("Crossfit"))
    }

    @Test fun `certificat invalide ou nom inconnu en https - aucun repli en clair`() {
        for (panne in listOf(javax.net.ssl.SSLHandshakeException("certificat"), java.net.UnknownHostException("strava.test"))) {
            serveur()
            settings.stravaUrl = "https://strava.test"
            FauxWeb.installer { throw panne }
            assertThrows(StravaError::class.java) { StravaSync.run(settings, db) }
            assertEquals(listOf("https"), FauxWeb.recues.map { it.url.protocol })
        }
    }

    @Test fun `sans debutLocal, le debut UTC passe a l'heure de Paris, changement d'heure compris`() {
        serveur("""{"activites":[{"stravaId":"1","sport":"Run","debut":"2026-10-24T06:00:00Z"},{"stravaId":"2","sport":"Run","debut":"2026-10-25T06:00:00Z"},{"stravaId":"3","sport":"Run","debut":"2026-11-09T23:30:00Z"}]}""")
        StravaSync.run(settings, db)
        assertEquals(listOf("2026-10-24 08:00:00", "2026-10-25 07:00:00", "2026-11-10 00:30:00"), db.stravaActivities().map { it.startLocal })
    }
}
