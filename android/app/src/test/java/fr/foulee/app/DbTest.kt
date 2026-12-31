package fr.foulee.app

import android.content.ContentValues
import fr.foulee.app.data.ActivityDetail
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.DailyRow
import fr.foulee.app.data.Db
import fr.foulee.app.data.FitnessRow
import fr.foulee.app.data.Lap
import fr.foulee.app.data.RunRecord
import fr.foulee.app.data.Sample
import fr.foulee.app.data.Secret
import fr.foulee.app.data.Settings
import fr.foulee.app.sync.StravaActivity
import fr.foulee.app.ui.AppState
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DbTest {
    private lateinit var db: Db

    @Before fun neuve() {
        db = Db(contexte)
        db.clear()
    }

    private fun colonnes(table: String) = db.readableDatabase.rawQuery("PRAGMA table_info($table)", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(1) else null }.toSet() }
    private fun tables() = db.readableDatabase.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toSet() }

    @Test fun `version et tables du schema`() {
        assertEquals(15, db.readableDatabase.version)
        assertTrue(tables().containsAll(listOf("activities", "daily", "fitness", "sync_runs", "activity_details", "strava_activities", "strava_sent", "checks", "detections", "app_log")))
    }

    @Test fun `upsert garde le titre, le type choisi et le TRIMP`() {
        db.upsert(activite(1))
        db.setIntervalTitle(1, "3 × 1000 m")
        db.setManualCategory(1, "competition")
        db.setTrimp(1, 77.0)
        db.setSpeciality(1, "5 km")
        db.setRecoveryMode(1, "200 m", true)
        db.upsert(activite(1, distance = 12000.0))
        val a = db.activities().single()
        assertEquals(12000.0, a.distance!!, 0.0)
        assertEquals("3 × 1000 m", a.intervalTitle)
        assertEquals("competition", a.manualCategory)
        assertEquals(77.0, a.trimp!!, 0.0)
        assertEquals("5 km", a.speciality)
        assertEquals(mapOf("200 m" to true), a.recoveryModes)
        db.setRecoveryMode(1, "200 m", null)
        assertEquals(emptyMap<String, Boolean>(), db.recoveryModesOf(1))
    }

    @Test fun `un titre de fractionne ne sort pas pour un velo`() {
        db.upsert(activite(2, type = "cycling"))
        db.setIntervalTitle(2, "6 × 1000 m")
        assertNull(db.activities().single().intervalTitle)
    }

    @Test fun `activites triees par depart et zones de FC relues`() {
        db.upsert(activite(2, "2026-11-11 07:00:00"))
        db.upsert(ActivityRow(1, "2026-11-10 07:00:00", "running", null, null, null, null, null, null, "", null, listOf(1.0, 2.0, 3.0, 4.0, 5.0)))
        val l = db.activities()
        assertEquals(listOf(1L, 2L), l.map { it.id })
        assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0), l[0].hrZones)
    }

    private val tour = Lap(1000.0, 240.0, 4.17, 155.0, null, 3.0, "ACTIVE", null)

    @Test fun `courbes, tours et parcours font l'aller retour, nulls compris`() {
        db.saveDetail(5, ActivityDetail(listOf(Sample(0.0, 0.0, null, null, 12.0)), listOf(48.1 to 2.2), listOf(tour)))
        val d = db.detail(5)!!
        assertNull(d.samples[0].hr)
        assertEquals(12.0, d.samples[0].ele!!, 0.0)
        assertEquals(listOf(48.1 to 2.2), d.track)
        assertEquals(listOf(48.1 to 2.2), db.track(5))
        assertNull(d.laps[0].maxHr)
        assertNull(d.laps[0].stepIndex)
        assertEquals("ACTIVE", d.laps[0].intensityType)
        assertEquals(setOf(5L), db.detailIds())
        assertEquals(setOf(5L), db.lapIds())
        db.deleteDetail(5)
        assertNull(db.detail(5))
    }

    @Test fun `des tours seuls ne comptent pas comme courbes et n'ecrasent pas les courbes`() {
        db.saveLaps(6, listOf(tour))
        assertEquals(setOf(6L), db.lapIds())
        assertEquals(emptySet<Long>(), db.detailIds())
        assertNull(db.detail(6))
        assertNull(db.track(6))
        db.saveDetail(7, ActivityDetail(listOf(Sample(0.0, 0.0, null, null, null)), emptyList(), emptyList()))
        db.saveLaps(7, listOf(tour))
        assertEquals(1, db.detail(7)!!.samples.size)
        assertEquals(1, db.lapsOf(listOf(6, 7))[7]!!.size)
        assertEquals(emptyMap<Long, List<Lap>>(), db.lapsOf(emptyList()))
    }

    private fun strava(id: String, nom: String = "Footing", garmin: Long? = null) =
        StravaActivity(id, "Run", nom, "desc", listOf("Race"), "2026-11-10 07:00:00", 3000.0, 2900.0, 10000.0, null, "2026-11-10T08:00:00Z", garmin)

    @Test fun `upsertStrava garde l'appariement`() {
        db.upsertStrava(listOf(strava("12")))
        db.setStravaMatch("12", 1)
        db.upsertStrava(listOf(strava("12", "Nouveau nom")))
        val s = db.stravaActivities().single()
        assertEquals("Nouveau nom", s.name)
        assertEquals(1L, s.garminId)
        assertEquals(listOf("Race"), s.labels)
        assertEquals(setOf(1L), db.matchedGarminIds())
        assertEquals(1, db.stravaCount())
    }

    @Test fun `les sorties Strava seules deviennent des lignes a identifiant negatif`() {
        db.upsertStrava(listOf(strava("12"), strava("abc"), strava("13")))
        db.setStravaMatch("13", 1)
        val l = db.stravaOnlyRows().single()
        assertEquals(-12L, l.id)
        assertEquals("running", l.type)
        assertEquals(10000.0 / 2900, l.averageSpeed!!, 1e-9)
        assertEquals(3000.0, l.duration!!, 0.0)
    }

    @Test fun `envois Strava memorises et remplaces`() {
        db.markStravaSent(listOf(Triple("s1", "footing", "auto")))
        db.markStravaSent(listOf(Triple("s1", "fractionne", "manuel")))
        assertEquals(mapOf("s1" to ("fractionne" to "manuel")), db.stravaSent())
    }

    @Test fun `jours, nuits manquantes et forme`() {
        db.upsert(DailyRow("2026-11-10", 45.0, null, null, null, null, null))
        db.upsert(DailyRow("2026-11-11", 45.0, null, null, 27000.0, null, null))
        assertEquals(setOf("2026-11-10"), db.daysWithoutNight("2026-11-01"))
        assertEquals(setOf("2026-11-10", "2026-11-11"), db.dailyDates())
        db.writableDatabase.update("daily", ContentValues().apply { put("ver", 1) }, "date = ?", arrayOf("2026-11-10"))
        assertEquals(setOf("2026-11-11"), db.dailyDates())
        db.upsert(FitnessRow("2026-11-11", 60.0, "PRODUCTIVE", 1.0, 2.0, 3.0, 4.0, 1.1, "OPTIMAL", 1.0, 2.0, 3.0, "BALANCED", 1000.0, 2100.0, 4700.0, 9900.0))
        assertEquals(60.0, db.fitnessRows().single().vo2Max!!, 0.0)
    }

    @Test fun `journaux bornes et purges`() {
        repeat(60) { db.addRun(RunRecord(it.toLong(), it.toLong(), "today", "manual", "success", null, 0, 0)) }
        assertEquals(50, db.runs(100).size)
        assertEquals(59L, db.runs(1)[0].startedAt)
        db.addLog("W", "essai", "x".repeat(700))
        db.addLog("I", "essai", "activité 42")
        assertEquals(600, db.logs(onlyProblems = true).first().msg.length)
        assertEquals(1, db.logsMatching("42").size)
        db.addCheck(1000, "alarme", "rien", 0, 5)
        db.addCheck(2000, "garmin-notif", "x", 0, 0)
        assertEquals(1, db.checkCountSince(0))
        assertEquals(2, db.checks().size)
        db.addDetection(1, 0, 600_000, "alarme")
        db.addDetection(1, 0, 999_000, "autre")
        assertEquals(10.0, db.detections().single().delayMinutes, 0.0)
    }

    @Test fun `clear vide toutes les tables de donnees`() {
        db.upsert(activite(1))
        db.upsert(DailyRow("2026-11-10", 1.0, null, null, null, null, null))
        db.saveLaps(1, listOf(tour))
        db.upsertStrava(listOf(strava("1")))
        db.markStravaSent(listOf(Triple("a", "b", "c")))
        db.addCheck(1, "a", "b", 0, 0)
        db.addDetection(1, 0, 1, "a")
        db.clear()
        for (t in listOf("activities", "daily", "fitness", "sync_runs", "activity_details", "strava_activities", "strava_sent", "checks", "detections")) {
            db.readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use {
                it.moveToFirst()
                assertEquals(t, 0, it.getInt(0))
            }
        }
        assertTrue(db.isEmpty())
    }

    @Test fun `une base en version 9 gagne les colonnes et les tables sans rien perdre`() {
        db.upsert(activite(1))
        db.setManualCategory(1, "long")
        db.writableDatabase.run {
            execSQL("ALTER TABLE activities DROP COLUMN recovery_modes")
            execSQL("ALTER TABLE activities DROP COLUMN speciality")
            execSQL("ALTER TABLE activities DROP COLUMN calories")
            for (t in listOf("checks", "detections", "app_log")) execSQL("DROP TABLE $t")
            for (c in listOf("kudos", "partners", "shoe")) execSQL("ALTER TABLE strava_activities DROP COLUMN $c")
            version = 9
        }
        db.close()
        db = Db(contexte)
        assertEquals("long", db.activities().single().manualCategory)
        assertTrue(colonnes("activities").containsAll(listOf("recovery_modes", "speciality")))
        assertTrue(tables().containsAll(listOf("checks", "detections", "app_log")))
    }

    @Test fun `une base en version 6 relit ses jours et cree la forme`() {
        db.upsert(DailyRow("2026-11-10", 45.0, null, null, null, null, null))
        db.writableDatabase.run {
            execSQL("ALTER TABLE activities DROP COLUMN vo2")
            execSQL("ALTER TABLE activities DROP COLUMN recovery_modes")
            execSQL("ALTER TABLE activities DROP COLUMN speciality")
            execSQL("ALTER TABLE activities DROP COLUMN calories")
            for (c in listOf("steps", "bb_low", "deep", "light", "rem", "awake", "ver")) execSQL("ALTER TABLE daily DROP COLUMN $c")
            for (t in listOf("fitness", "strava_activities", "strava_sent", "checks", "detections", "app_log")) execSQL("DROP TABLE $t")
            version = 6
        }
        db.close()
        db = Db(contexte)
        assertEquals("2026-11-10", db.dailyRows().single().date)
        assertEquals("ces jours doivent être relus", emptySet<String>(), db.dailyDates())
        assertTrue(tables().containsAll(listOf("fitness", "strava_activities", "strava_sent")))
    }

    @Test fun `une base d'avant la version 2 repart de zero`() {
        db.upsert(activite(1))
        db.writableDatabase.run {
            // Le schéma d'alors n'avait aucune des tables ajoutées ensuite
            for (t in listOf("fitness", "strava_activities", "strava_sent", "checks", "detections", "app_log")) execSQL("DROP TABLE $t")
            version = 1
        }
        db.close()
        db = Db(contexte)
        assertTrue(db.isEmpty())
        assertEquals(15, db.readableDatabase.version)
    }

    /** Ramène le schéma actuel à celui de la version [v] (de 2 à 14). */
    private fun vieillir(v: Int) = db.writableDatabase.run {
        fun sans(table: String, vararg colonnes: String) = colonnes.forEach { execSQL("ALTER TABLE $table DROP COLUMN $it") }
        fun jeter(vararg t: String) = t.forEach { execSQL("DROP TABLE $it") }
        if (v < 14) sans("activities", "calories")
        if (v in 8..14) sans("strava_activities", "partners", "shoe")
        if (v in 8..13) sans("strava_activities", "kudos")
        if (v < 13) jeter("app_log")
        if (v < 12) jeter("checks", "detections")
        if (v < 11) sans("activities", "speciality")
        if (v < 10) sans("activities", "recovery_modes")
        if (v < 9) jeter("strava_sent")
        if (v < 8) jeter("strava_activities")
        if (v < 7) {
            sans("activities", "vo2")
            sans("daily", "steps", "bb_low", "deep", "light", "rem", "awake", "ver")
            jeter("fitness")
        }
        if (v < 6) sans("activities", "tmin")
        if (v < 5) {
            sans("activities", "hr_zones", "aerobic_te", "anaerobic_te", "te_label", "cadence", "stride", "interval_title", "manual_category", "trimp")
            if (v >= 4) sans("activity_details", "laps")
        }
        if (v < 4) jeter("activity_details")
        if (v < 3) jeter("sync_runs")
        version = v
    }

    @Test fun `chaque version de 2 a 14 monte en 15 sans perdre les donnees`() {
        val schema = { listOf("activities", "daily", "activity_details", "fitness", "sync_runs", "strava_activities", "strava_sent", "checks", "detections", "app_log").associateWith(::colonnes) }
        val attendu = schema()
        for (v in 2..14) {
            db.clear()
            db.upsert(activite(1))
            db.setManualCategory(1, "long")
            db.upsert(DailyRow("2026-11-10", 45.0, null, null, null, null, null))
            db.saveDetail(1, ActivityDetail(listOf(Sample(0.0, 0.0, null, null, null)), emptyList(), listOf(tour)))
            vieillir(v)
            db.close()
            db = Db(contexte)
            assertEquals("depuis $v", 15, db.readableDatabase.version)
            assertEquals("schéma depuis $v", attendu, schema())
            assertEquals("activité depuis $v", 10000.0, db.activities().single().distance!!, 0.0)
            assertEquals("jour depuis $v", 45.0, db.dailyRows().single().restingHr!!, 0.0)
            assertEquals("type choisi depuis $v", if (v >= 5) "long" else null, db.activities().single().manualCategory)
            // En version 4, la colonne des tours vient d'être ajoutée : la courbe reste, les tours sont à relire
            if (v >= 4) assertEquals("courbe depuis $v", 1, db.readableDatabase.rawQuery("SELECT samples FROM activity_details WHERE id = 1", null).use { it.count })
            assertEquals("tours depuis $v", if (v >= 5) setOf(1L) else emptySet<Long>(), db.lapIds())
        }
    }

    private fun refreshTitles(state: AppState) = AppState::class.java.getDeclaredMethod("refreshTitles").apply { isAccessible = true }.invoke(state)

    @Test fun `les titres sont identiques avant et apres refreshTitles`() {
        val cas = org.json.JSONArray(fixture("desktop/core/fixtures/synth.json")).objets().filterIndexed { i, _ -> i % 7 == 0 }
        cas.forEachIndexed { i, c ->
            val id = i + 1L
            db.upsert(activite(id))
            db.saveLaps(id, c.getJSONArray("laps").objets().map { PariteTest().tour(it) })
            db.refreshTitle(id)
        }
        val avant = db.activities().map { it.id to it.intervalTitle }
        assertTrue(avant.count { it.second != null } > 20)
        val settings = Settings(contexte)
        settings.titlesVersion = 0
        refreshTitles(AppState(contexte))
        assertEquals(avant, db.activities().map { it.id to it.intervalTitle })
        assertTrue(settings.titlesVersion > 0)
    }

    @Test fun `un lot d'envois Strava est atomique`() {
        db.writableDatabase.execSQL("CREATE TRIGGER panne BEFORE INSERT ON strava_sent WHEN NEW.key = 'b' BEGIN SELECT RAISE(ABORT, 'panne'); END")
        assertThrows(Exception::class.java) { db.markStravaSent(listOf(Triple("a", "x", "y"), Triple("b", "x", "y"))) }
        assertTrue(db.stravaSent().isEmpty())
        db.writableDatabase.execSQL("DROP TRIGGER panne")
    }

    @Test fun `un lot de sorties Strava est atomique`() {
        db.writableDatabase.execSQL("CREATE TRIGGER panne BEFORE INSERT ON strava_activities WHEN NEW.strava_id = '2' BEGIN SELECT RAISE(ABORT, 'panne'); END")
        runCatching { db.upsertStrava(listOf(strava("1"), strava("2"))) }
        val n = db.stravaCount()
        db.writableDatabase.execSQL("DROP TRIGGER panne")
        assertEquals(0, n)
    }

    @Test fun `le journal reste borne apres plus de 100 appels`() {
        val w = db.writableDatabase
        w.execSQL("DELETE FROM app_log")
        w.beginTransaction()
        repeat(3000) { w.execSQL("INSERT INTO app_log (at, level, tag, msg) VALUES (?, 'I', 't', 'ancien')", arrayOf(System.currentTimeMillis())) }
        w.execSQL("INSERT INTO app_log (at, level, tag, msg) VALUES (0, 'I', 't', 'périmé')")
        w.setTransactionSuccessful()
        w.endTransaction()
        repeat(150) { db.addLog("I", "t", "nouveau $it") }
        val total = w.rawQuery("SELECT COUNT(*) FROM app_log", null).use {
            it.moveToFirst()
            it.getInt(0)
        }
        assertTrue("$total lignes", total in 3000..3099)
        assertEquals("nouveau 149", db.logs(1)[0].msg)
        assertTrue(db.logsMatching("périmé").isEmpty())
    }

    @Test fun `clear vide aussi le journal`() {
        db.addLog("I", "t", "x")
        db.clear()
        assertTrue(db.logs().isEmpty())
    }

    @Test fun `tout effacer couvre toutes les tables de la base`() {
        val tables = db.readableDatabase.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN ('android_metadata', 'sqlite_sequence')", null)
            .use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList() }
        assertTrue(tables.size >= 10)
        for (t in tables) {
            val colonnes = db.readableDatabase.rawQuery("PRAGMA table_info($t)", null).use { c -> generateSequence { if (c.moveToNext()) Triple(c.getString(1), c.getString(2), c.getInt(3)) else null }.toList() }
            val obligatoires = colonnes.filter { it.third == 1 || it.first == "id" || it.first == "date" || it.first == "key" || it.first == "activity_id" || it.first == "strava_id" }
            db.writableDatabase.execSQL("INSERT OR REPLACE INTO $t (${obligatoires.joinToString { it.first }}) VALUES (${obligatoires.joinToString { "1" }})")
        }
        db.clear()
        for (t in tables) assertEquals(
            t,
            0,
            db.readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use {
                it.moveToFirst()
                it.getInt(0)
            }
        )
    }

    @Test fun `une transaction interrompue n'ecrit rien`() {
        assertThrows(IllegalStateException::class.java) {
            db.inTransaction {
                db.addCheck(1, "t", "rien", 0, 0)
                error("panne")
            }
        }
        assertTrue(db.checks().isEmpty())
    }
}

/** Secret.kt : ce qui n'est pas chiffré ou ne s'ouvre plus est refusé, sans jamais écrire la valeur. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class SecretTest {
    @Test fun `une valeur en clair est refusee apres la migration, les anciennes sont chiffrees une fois`() {
        cleDeTest()
        val prefs = contexte.getSharedPreferences("foulee", android.content.Context.MODE_PRIVATE)
        prefs.edit().putString("oauth1Token", "ancien-jeton").commit()
        assertEquals("ancien-jeton", Settings(contexte).oauth1Token)
        assertTrue(Secret.isEncrypted(prefs.getString("oauth1Token", "")!!))
        prefs.edit().putString("oauth1Token", "pose-en-clair").commit()
        assertNull(Settings(contexte).oauth1Token)
        assertTrue(Db(contexte).logs().any { it.msg.contains("oauth1Token") && it.msg.contains("en clair") && !it.msg.contains("pose-en-clair") })
    }

    @Test fun `une valeur que la cle n'ouvre plus est nulle et notee`() {
        cleDeTest()
        val illisible = "enc:" + android.util.Base64.encodeToString(ByteArray(40), android.util.Base64.NO_WRAP)
        var raison = ""
        assertNull(Secret.decrypt(illisible) { raison = it })
        assertTrue(raison.startsWith("illisible"))
    }
}
