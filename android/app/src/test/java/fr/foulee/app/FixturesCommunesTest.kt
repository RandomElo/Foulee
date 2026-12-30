package fr.foulee.app

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.DailyRow
import fr.foulee.app.data.Sample
import fr.foulee.app.domain.Analysis
import fr.foulee.app.domain.HealthSummary
import fr.foulee.app.domain.Hills
import fr.foulee.app.domain.Insights
import fr.foulee.app.domain.Intervals
import fr.foulee.app.domain.RecoveryAlert
import fr.foulee.app.domain.RecoveryCheck
import fr.foulee.app.domain.SessionHistory
import fr.foulee.app.domain.SessionRemark
import fr.foulee.app.domain.StravaTextBuilder
import fr.foulee.app.domain.UserRefs
import fr.foulee.app.domain.WeekReview
import fr.foulee.app.domain.WeekReviews
import fr.foulee.app.sync.StravaActivity
import fr.foulee.app.ui.Review
import fr.foulee.app.ui.ReviewItem
import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Jeux de shared/fixtures, attendus identiques à ceux de fixtures-communes.test.ts et sessionanalysis.test.ts. */
@RunWith(RobolectricTestRunner::class)
class FixturesCommunesTest {
    @After fun remettre() {
        UserRefs.hrMax = 0
        UserRefs.hrRest = 0
        UserRefs.vma = 0.0
        UserRefs.rec5 = 0.0
        UserRefs.rec10 = 0.0
        UserRefs.recHalf = 0.0
    }

    private val synth by lazy { JSONArray(fixture("desktop/core/fixtures/synth.json")).objets() }
    private val charge by lazy { JSONObject(fixture("desktop/core/fixtures/charge.json")).getJSONArray("charge").objets() }

    private fun references(o: JSONObject) {
        UserRefs.vma = o.getDouble("vma")
        UserRefs.rec5 = o.getDouble("rec5")
        UserRefs.rec10 = o.getDouble("rec10")
        UserRefs.recHalf = o.getDouble("recHalf")
    }

    private fun tours(a: JSONArray) = a.objets().map { PariteTest().tour(it) }

    @Test fun `commentaires de seance`() {
        val f = JSONObject(partage("seances.json"))
        references(f.getJSONObject("refs"))
        val db = baseAvec(f.getJSONArray("activities").objets().map(::ligneJson), f.getJSONArray("daily").objets().map(::jourJson))
        val laps = (0 until f.getJSONArray("laps").length()).map { tours(f.getJSONArray("laps").getJSONArray(it)) }
        laps.forEachIndexed { i, l -> db.saveLaps(i + 1L, l) }
        val history = SessionHistory(db.activities(), db, Insights.analyze(db, LocalDate.parse(f.getString("today"))))
        for (x in f.getJSONArray("attendu").objets()) {
            val id = x.getLong("id")
            val a = history.analyze(id, emptyList(), laps[id.toInt() - 1])!!
            egal(obj("id" to id, "remark" to SessionRemark.of(a), "verdict" to a.verdict, "paceIndex" to a.paceIndex, "paceDelta" to a.paceDeltaSecPerKm, "hrDelta" to a.hrDelta, "fade" to a.fadePct, "score" to a.score, "summary" to a.summary, "paragraphs" to tab(a.paragraphs)), x, "séance $id")
        }
    }

    @Test fun `textes Strava`() {
        val f = JSONObject(partage("textes-strava.json"))
        references(f.getJSONObject("refs"))
        for (x in f.getJSONArray("textes").objets()) {
            val i = x.getInt("i")
            val a = Intervals.analyze(tours(synth[i].getJSONArray("laps")))!!
            assertEquals("spé $i", x.strOuNull("spe"), StravaTextBuilder.proposedSpeciality(a))
            val semaine = if (i % 5 != 0) null else WeekReview(LocalDate.parse("2026-11-09"), 60.0, 5, 5, 0.0, null, null, emptyList(), null)
            val t = StravaTextBuilder.build(
                a,
                if (i % 2 == 1) 14.9 else null,
                if (i % 3 != 0) "Répétitions irrégulières." else null,
                x.strOuNull("spe"),
                semaine,
                if (i % 7 != 0) null else "Récupération faible ce matin (forme 40/100)."
            )
            assertEquals("nom $i", x.getString("name"), t.name)
            assertEquals("description $i", x.getString("description"), t.description)
        }
    }

    @Test fun `la description ecrite a la main reste devant les chiffres`() {
        val s = StravaTextBuilder.append("Belle séance", listOf("Charge 14,9/20 (Progression)"))
        assertEquals("Belle séance\n\nCharge 14,9/20 (Progression)\n${StravaTextBuilder.APPENDED}", s)
        assertEquals("Belle séance", StravaTextBuilder.ownText(s))
        assertEquals(s, StravaTextBuilder.append(s, listOf("Charge 14,9/20 (Progression)")))
    }

    private class Jeu(val today: LocalDate, val acts: List<ActivityRow>, val daily: List<DailyRow>, val an: Analysis)

    private fun jeu(n: Int): Jeu {
        val c = charge[n]
        UserRefs.hrMax = c.getInt("hrMax")
        UserRefs.hrRest = c.getInt("hrRest")
        val acts = c.getJSONArray("activities").objets().map { o ->
            val id = o.getLong("id")
            val zones = if (id % 3 == 0L) listOf(60.0, 600.0, 600.0, (id % 7) * 60.0, (id % 5) * 30.0) else null
            val labels = o.optJSONArray("stravaLabels")?.let { a -> (0 until a.length()).map { a.getString(it) } }
            val l = ligneJson(o)
            ActivityRow(
                l.id, l.startLocal, l.type, l.distance, l.duration, l.averageSpeed, l.averageHr, l.maxHr, l.trainingLoad, l.name, l.elevation, zones,
                intervalTitle = l.intervalTitle, manualCategory = l.manualCategory, trimp = l.trimp,
                strava = labels?.let { StravaActivity("s$id", "Run", "Sortie", "", it, l.startLocal, null, null, null, null, null) }
            )
        }
        val daily = c.getJSONArray("daily").objets().map(::jourJson)
        val today = LocalDate.parse(c.getString("today"))
        return Jeu(today, acts, daily, Insights.analyze(baseAvec(acts, daily), today))
    }

    @Test fun `indicateurs de sante`() {
        val cas = JSONObject(partage("sante.json")).getJSONArray("sante").objets()
        for ((n, liste) in cas.groupBy { it.getInt("jeu") }) {
            val j = jeu(n)
            for (x in liste) {
                val obtenu = tab(
                    HealthSummary.compute(x.getInt("jours"), j.acts.sortedBy { it.startLocal }, j.daily, j.an, j.today).map { m ->
                        obj(
                            "key" to m.key, "label" to m.label, "value" to m.value, "unit" to m.unit, "status" to m.status, "statusLabel" to m.statusLabel, "delta" to m.delta, "sentence" to m.sentence,
                            "series" to tab(m.series.map { tab(listOf(it.first, it.second)) }), "inverted" to m.inverted, "numeric" to m.numeric, "band" to m.band?.let { tab(listOf(it.first, it.second)) }
                        )
                    }
                )
                egal(obtenu, x.getJSONArray("metrics"), "jeu $n, ${x.getInt("jours")} j")
            }
        }
    }

    private fun aClasser(l: List<ReviewItem>) = tab(l.map { obj("id" to it.activity.id, "detected" to it.detected, "score" to it.score, "reasons" to tab(it.reasons)) })

    @Test fun `a classer`() {
        val f = JSONObject(partage("bilan.json"))
        val sorties = f.getJSONArray("sorties").objets().map(::ligneJson)
        for (x in f.getJSONArray("classerJeux").objets()) {
            val j = jeu(x.getInt("jeu"))
            egal(aClasser(Review.list(j.acts, j.an)), x.getJSONArray("sorties"), "jeu ${x.getInt("jeu")}")
        }
        UserRefs.hrMax = f.getInt("hrMax")
        UserRefs.hrRest = 0
        egal(aClasser(Review.list(sorties, Insights.analyze(baseAvec(sorties), LocalDate.parse("2026-11-14")))), f.getJSONArray("classerMain"), "à la main")
    }

    @Test fun `bilan de la semaine`() {
        for ((n, liste) in JSONObject(partage("bilan.json")).getJSONArray("bilans").objets().groupBy { it.getInt("jeu") }) {
            val j = jeu(n)
            for (x in liste) {
                val w = WeekReviews.of(LocalDate.parse(x.getString("date")), j.acts, j.an, null)
                egal(w?.let { tab(it.lines) }, x.get("lignes"), "lignes $n ${x.getString("date")}")
                egal(w?.let { tab(listOf(it.km, it.sessions, it.runs, it.lastKm, it.load, it.intensePct)) }, x.get("chiffres"), "chiffres $n ${x.getString("date")}")
            }
        }
    }

    private fun alerte(decalage: Long): RecoveryAlert? {
        val f = JSONObject(partage("alerte.json"))
        val today = LocalDate.now()
        val n = f.getInt("jours")
        val daily = (0 until n).map { i -> jourJson(JSONObject(f.getJSONObject(if (i == n - 1) "mauvais" else "normal").toString()).put("date", today.minusDays(decalage + n - 1 - i).toString()).put("steps", JSONObject.NULL)) }
        val acts = listOf(ActivityRow(1, "${today.minusDays(f.getLong("seanceDureIlYA"))} 18:00:00", "running", 10000.0, 3000.0, 3.3, 160.0, 180.0, null, "x", null, intervalTitle = f.getString("titreSeance")))
        return RecoveryCheck.alert(Insights.analyze(baseAvec(acts, daily), today), acts, today)
    }

    @Test fun `alerte de recuperation`() {
        val a = alerte(0)!!
        assertTrue(a.score < RecoveryCheck.LIMIT)
        assertTrue("Séance dure récente : 6 × 1000 m" in a.causes)
        assertTrue(a.causes.any { it.startsWith("Nuit courte : 4 h 00") })
        assertEquals("Aujourd'hui : repos ou footing très facile.", a.tips.last())
        assertNull("une nuit ancienne n'alerte pas", alerte(5))
        assertEquals(listOf(null, null, "Récupération faible ce matin (forme 51/100)."), listOf(null, 52, 51).map(RecoveryCheck::line))
    }

    @Test fun `cotes`() {
        for (c in JSONObject(partage("cotes.json")).getJSONArray("cotes").objets()) {
            val p = c.getJSONArray("points")
            val samples = (0 until p.length()).map {
                val r = p.getJSONArray(it)
                Sample(if (r.isNull(1)) null else r.getDouble(1), r.getDouble(0), null, null, r.getDouble(2))
            }
            assertEquals(c.getString("name"), c.strOuNull("titre"), Hills.title(samples))
        }
    }

    /** Séances réelles d'Eloi : jamais versionnées, rejouées seulement si le banc les a exportées. */
    @Test fun `detection - seances reelles`() {
        val fichier = File(racine, "desktop/core/fixtures-locales/reels.json")
        assumeTrue("reels.json absent", fichier.exists())
        val ecarts = JSONArray(fichier.readText()).objets().filter { c ->
            runCatching { egal(Intervals.analyze(tours(c.getJSONArray("laps")))?.let { PariteTest().resume(it) }, c.get("kotlin")) }.isFailure
        }.map { "${it.optString("id")} ${it.optString("date")}" }
        assertEquals(emptyList<String>(), ecarts)
    }
}
