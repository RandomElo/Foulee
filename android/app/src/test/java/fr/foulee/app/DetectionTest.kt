package fr.foulee.app

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import fr.foulee.app.data.Db
import fr.foulee.app.data.DetectionRow
import fr.foulee.app.data.Run
import fr.foulee.app.data.Settings
import fr.foulee.app.domain.Form
import fr.foulee.app.sync.RunChecker
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class DetectionTest {
    private lateinit var db: Db
    private lateinit var settings: Settings

    @Before fun preparer() {
        contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit().clear().commit()
        connecter(contexte)
        settings = Settings(contexte)
        settings.initialized = true
        FauxWeb.installer(::fauxGarmin)
        db = Db(contexte)
        db.clear()
    }

    private val alarmes get() = shadowOf(contexte.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @Test fun `delais medians et 90e centile`() {
        fun d(min: Long) = DetectionRow(1, 0, min * 60_000, "x")
        assertNull(Detection.delayStats(emptyList()))
        assertNull(Detection.delayStats(listOf(d(-5))))
        assertEquals(5.0 to 5.0, Detection.delayStats(listOf(d(5))))
        assertEquals(2.5 to 4.0, Detection.delayStats(listOf(d(4), d(1), d(3), d(2))))
        assertEquals(3.0 to 5.0, Detection.delayStats((1L..5L).map(::d)))
    }

    @Test fun `l'alarme est posee a 5 ou 30 minutes`() {
        val avant = System.currentTimeMillis()
        Detection.scheduleAlarm(contexte)
        val dans = alarmes.single().triggerAtTime - avant
        val attendu = if (java.time.LocalTime.now().hour < 6) 30 * 60_000L else 5 * 60_000L
        assertEquals(attendu.toDouble(), dans.toDouble(), 10_000.0)
    }

    @Test fun `alarme sans compte - rien n'est pose ni appele`() {
        contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE).edit().clear().commit()
        CheckReceiver().onReceive(contexte, Intent(Detection.ACTION_CHECK))
        assertTrue(alarmes.isEmpty())
        assertTrue(FauxWeb.recues.isEmpty())
    }

    @Test fun `notification d'un autre canal - notee sans appel`() {
        Detection.onGarminNotification(contexte, "posée", "METEO")
        assertEquals("notification posée, canal METEO (ignorée)", db.checks().single().result)
        assertTrue(FauxWeb.recues.isEmpty())
    }

    @Test fun `regard rapide - course nouvelle, deja vue, reseau, session`() {
        assertTrue(RunChecker.quickLook(contexte, "test"))
        settings.seenIds = setOf("9001")
        assertFalse(RunChecker.quickLook(contexte, "test"))
        assertEquals("rien", db.checks(1)[0].result)
        FauxWeb.installer { 400 to "" }
        assertFalse(RunChecker.quickLook(contexte, "test"))
        assertEquals("réseau", db.checks(1)[0].result)
        FauxWeb.installer { 403 to "" }
        assertFalse(RunChecker.quickLook(contexte, "test"))
        assertEquals("connexion", db.checks(1)[0].result)
    }

    @Test fun `surveillance coupee ou avant la premiere synchro - rien`() {
        settings.autoCheck = false
        assertFalse(RunChecker.quickLook(contexte, "test"))
        assertNull(RunChecker.unseen(contexte))
        assertTrue(RunChecker.check(contexte, "test").isEmpty())
        settings.autoCheck = true
        settings.initialized = false
        assertNull(RunChecker.unseen(contexte))
        assertTrue(FauxWeb.recues.isEmpty())
    }

    @Test fun `premiere synchro - les courses presentes sont marquees vues`() {
        db.upsert(activite(1))
        db.upsert(activite(2, type = "cycling"))
        settings.initialized = false
        RunChecker.markAllSeen(contexte)
        assertEquals(setOf("1"), settings.seenIds)
        assertTrue(settings.initialized)
    }

    @Test fun `une course trop ancienne est marquee vue sans notification`() {
        assertTrue(RunChecker.check(contexte, "test").isEmpty())
        assertTrue("9001" in settings.seenIds)
        assertTrue(db.logs().any { it.msg.contains("trop ancienne") })
        assertTrue(db.detections().isEmpty())
    }

    @Test fun `reponse illisible de Garmin`() {
        FauxWeb.installer { 200 to "<html>panne</html>" }
        assertFalse(RunChecker.quickLook(contexte, "test"))
    }

    @Test fun `resume de la notification`() {
        val r = Run.from(activite(1, distance = 10_050.0), Form(null, null, null, null))
        assertEquals("Course terminée : 10,1 km", r.title)
        assertEquals("Allure 5:03 /km · Charge globale n/d", r.summary)
        assertEquals("4:32 /km", Run.formatPace(272.4))
    }

    private fun courseRecente(r: FauxWeb.Requete): Pair<Int, String> {
        if (!r.url.path.endsWith("/search/activities")) return fauxGarmin(r)
        val debut = java.time.LocalDateTime.now().minusHours(1).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        return 200 to """{"items":[{"activityId":7001,"activityName":"Footing","startTimeLocal":"$debut","activityType":{"typeKey":"running"},"distance":8000,"duration":1800,"averageSpeed":4.4}]}""".let { org.json.JSONObject(it).getJSONArray("items").toString() }
            .let { if (r.url.query.contains("limit=5")) """{"items":$it}""" else it }
    }

    @Test fun `une course nouvelle est synchronisee, notifiee, notee et marquee vue`() {
        shadowOf(contexte as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        FauxWeb.installer(::courseRecente)
        val runs = RunChecker.check(contexte, "test")
        assertEquals(listOf(7001L), runs.map { it.id })
        val notif = shadowOf(contexte.getSystemService(android.app.NotificationManager::class.java)).getNotification(7001)
        assertEquals("Course terminée : 8,0 km", notif.extras.getString("android.title"))
        assertEquals(7001L, db.detections().single().activityId)
        assertEquals("test", db.detections().single().source)
        assertTrue("7001" in settings.seenIds)
        assertEquals("course", db.checks(1)[0].result)
        assertTrue("pas de seconde notification", RunChecker.check(contexte, "test").isEmpty())
    }

    private fun alarmeRecue() {
        contexte.sendBroadcast(Intent(contexte, CheckReceiver::class.java).setAction(Detection.ACTION_CHECK))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val fin = System.currentTimeMillis() + 10_000
        while (db.checks().isEmpty() && System.currentTimeMillis() < fin) Thread.sleep(20)
    }

    @Test fun `l'alarme est rearmee apres une panne reseau`() {
        FauxWeb.installer { 400 to "" }
        alarmeRecue()
        assertEquals("réseau", db.checks().single().result)
        assertEquals(1, alarmes.size)
    }

    @Test fun `l'alarme est rearmee apres une session refusee`() {
        FauxWeb.installer { 403 to "" }
        alarmeRecue()
        assertEquals("connexion", db.checks().single().result)
        assertEquals(1, alarmes.size)
    }
}
