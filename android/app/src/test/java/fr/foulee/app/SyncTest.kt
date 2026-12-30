package fr.foulee.app

import fr.foulee.app.data.DailyRow
import fr.foulee.app.data.Db
import fr.foulee.app.sync.AuthException
import fr.foulee.app.sync.GarminAuth
import fr.foulee.app.sync.Sync
import java.io.IOException
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Sync et GarminAuth contre le faux web : aucun appel réseau, données inventées. */
@RunWith(RobolectricTestRunner::class)
class SyncTest {
    private lateinit var db: Db
    private lateinit var auth: GarminAuth
    private val f = JSONObject(partage("garmin.json"))

    @Before fun preparer() {
        connecter(contexte)
        FauxWeb.installer(::fauxGarmin)
        db = Db(contexte)
        db.clear()
        auth = GarminAuth(contexte)
    }

    @Test fun `activites Garmin rangees comme sur le PC`() {
        Sync.activities(auth, db, false)
        val parId = db.activities().associateBy { it.id }
        for (e in f.getJSONArray("expected").objets()) {
            val a = parId.getValue(e.getLong("id"))
            egal(obj("id" to a.id, "start" to a.startLocal, "type" to a.type, "name" to a.name, "distance" to a.distance, "duration" to a.duration, "speed" to a.averageSpeed, "hr" to a.averageHr, "maxHr" to a.maxHr, "load" to a.trainingLoad, "elevation" to a.elevation), e, "activité ${a.id}")
        }
        val tempo = parId.getValue(9001)
        assertEquals(listOf(60.0, 1200.0, 900.0, 240.0, 0.0), tempo.hrZones)
        assertEquals(8.5, tempo.minTemperature!!, 0.0)
        assertEquals("TEMPO", tempo.teLabel)
        assertEquals(137.0, tempo.strideLength!!, 0.0)
        assertNull(parId.getValue(9002).hrZones)
        assertEquals("Bearer faux-acces", FauxWeb.recues.first().entetes["Authorization"])
    }

    @Test fun `relire ne double rien et garde le choix`() {
        Sync.activities(auth, db, false)
        db.setManualCategory(9001, "competition")
        Sync.activities(auth, db, false)
        assertEquals(3, db.activityCount())
        assertEquals("competition", db.activities().first { it.id == 9001L }.manualCategory)
    }

    @Test fun `historique complet annonce sa progression`() {
        val vus = mutableListOf<Pair<Int, Int>>()
        Sync.activities(auth, db, true, 3) { a, b -> vus += a to b }
        assertEquals(listOf(3 to 3), vus)
    }

    @Test fun `courses recentes pour la surveillance`() = assertEquals(listOf(9001L), Sync.recentRunIds(auth))

    @Test fun `tours et courbes d'une activite`() {
        Sync.activities(auth, db, false)
        val d = Sync.detail(auth, db, 9001)
        val attendus = f.getJSONArray("expectedLaps").objets()
        egal(tab(d.laps.map { obj("distance" to it.distance, "duration" to it.duration, "intensity" to it.intensityType, "step" to it.stepIndex) }), f.getJSONArray("expectedLaps"), "tours")
        assertEquals(2, attendus.size)
        assertEquals(2, d.samples.size)
        assertNull(d.samples[0].speed)
        assertEquals(listOf(48.1 to 2.1), d.track)
        assertNotNull(db.activities().first { it.id == 9001L }.trimp)
    }

    @Test fun `details - les activites de 1 km et plus sans courbes, puis les tours seuls`() {
        Sync.activities(auth, db, false)
        assertEquals(1, Sync.detailsPlan(db, 10, 10))
        assertEquals(1, Sync.details(auth, db, 10, 10))
        assertEquals(0, Sync.detailsPlan(db, 10, 10))
        db.upsert(activite(1, "2025-01-01 07:00:00"))
        db.upsert(activite(2, "2025-02-01 07:00:00"))
        assertEquals(2, Sync.details(auth, db, 1, 5))
        assertTrue(1L in db.lapIds())
        assertFalse(1L in db.detailIds())
        assertTrue(2L in db.detailIds())
    }

    @Test fun `un jour de sante lu et la valeur negative ignoree`() {
        val j = f.getJSONObject("day")
        assertEquals(1, Sync.daily(auth, db, "test-user", listOf(j.getString("date"))))
        val d = db.dailyRows().single()
        egal(obj("restingHr" to d.restingHr, "stress" to d.avgStress, "battery" to d.bodyBatteryHigh, "sleep" to d.sleepSeconds, "score" to d.sleepScore, "hrv" to d.hrvNight, "steps" to d.steps), j.get("expected"), "jour")
        val n = f.getJSONObject("dayStressNegative")
        FauxWeb.installer { r ->
            val p = r.url.path
            200 to when {
                p.contains("usersummary") -> n.getJSONObject("summary").toString()
                p.contains("dailySleepData") -> n.getJSONObject("sleep").toString()
                else -> n.getJSONObject("hrv").toString()
            }
        }
        Sync.daily(auth, db, "test-user", listOf(n.getString("date")))
        val d2 = db.dailyRows().first { it.date == n.getString("date") }
        egal(obj("restingHr" to d2.restingHr, "stress" to d2.avgStress, "hrv" to d2.hrvNight), n.get("expected"), "stress négatif")
    }

    @Test fun `panne totale d'un jour - rien n'est enregistre`() {
        FauxWeb.installer { 404 to "" }
        assertEquals(0, Sync.daily(auth, db, "test-user", listOf("2026-11-13")))
        assertEquals(0, db.dailyCount())
    }

    @Test(expected = AuthException::class)
    fun `session refusee - AuthException`() {
        FauxWeb.installer { 403 to "" }
        Sync.activities(auth, db, false)
    }

    @Test fun `erreur serveur non auth - IOException avec le code`() {
        FauxWeb.installer { 400 to "" }
        val e = assertThrows(IOException::class.java) { Sync.activities(auth, db, false) }
        assertTrue(e.message!!.contains("HTTP 400"))
    }

    @Test fun `jours voulus - recents puis manquants, et ceux sans nuit relus`() {
        val t = LocalDate.now()
        for (k in 0..20L) db.upsert(DailyRow(t.minusDays(k).toString(), 45.0, null, null, if (k == 10L) null else 27000.0, null, if (k == 10L) null else 60.0))
        val l = Sync.wantedDays(db, 3, 4)
        assertEquals(listOf(0L, 1, 2, 10, 21, 22, 23).map { t.minusDays(it).toString() }, l)
    }

    @Test fun `forme du jour`() {
        FauxWeb.installer { r ->
            200 to if (r.url.path.contains("trainingstatus")) """{"mostRecentVO2Max":{"generic":{"vo2MaxValue":60}},"mostRecentTrainingStatus":{"latestTrainingStatusData":{"1":{"trainingStatusFeedbackPhrase":"PRODUCTIVE_3"}}}}""" else """{"time5K":1000}"""
        }
        Sync.fitness(auth, db, "test-user")
        val x = db.fitnessRows().single()
        assertEquals(60.0, x.vo2Max!!, 0.0)
        assertEquals("PRODUCTIVE", x.status)
        assertEquals(1000.0, x.race5k!!, 0.0)
        assertNull(x.acuteLoad)
    }

    @Test fun `a 00 h 30 a Paris, les jours a lire partent du jour local`() {
        val horloge = java.time.Clock.fixed(java.time.Instant.parse("2026-11-09T23:30:00Z"), java.time.ZoneId.of("Europe/Paris"))
        assertEquals(listOf("2026-11-10", "2026-11-09", "2026-11-08"), Sync.wantedDays(db, 3, 0, LocalDate.now(horloge)))
    }
}
