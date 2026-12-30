package fr.foulee.app

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.DailyRow
import fr.foulee.app.data.Lap
import fr.foulee.app.data.Sample
import fr.foulee.app.domain.GlobalParts
import fr.foulee.app.domain.Insights
import fr.foulee.app.domain.IntervalAnalysis
import fr.foulee.app.domain.Intervals
import fr.foulee.app.domain.LoadCompare
import fr.foulee.app.domain.LoadWindow
import fr.foulee.app.domain.LoadZones
import fr.foulee.app.domain.Readiness
import fr.foulee.app.domain.RecoveryWeeks
import fr.foulee.app.domain.Split
import fr.foulee.app.domain.Splits
import fr.foulee.app.domain.StravaTitle
import fr.foulee.app.domain.UserRefs
import fr.foulee.app.sync.StravaActivity
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Mêmes jeux que Vitest (desktop/core/fixtures, shared/fixtures) : la logique Kotlin ne bouge pas sans qu'on le voie. */
@RunWith(RobolectricTestRunner::class)
class PariteTest {
    @After fun remettre() {
        UserRefs.hrMax = 0
        UserRefs.hrRest = 0
    }

    internal fun tour(o: JSONObject) = Lap(
        o.dblOuNull("distance"),
        o.dblOuNull("duration"),
        o.dblOuNull("averageSpeed"),
        o.dblOuNull("averageHr"),
        o.dblOuNull("maxHr"),
        o.dblOuNull("elevationGain"),
        o.strOuNull("intensityType"),
        if (o.isNull("stepIndex")) null else o.getInt("stepIndex")
    )

    internal fun resume(a: IntervalAnalysis): JSONObject {
        val l = Intervals.layout(a)
        return obj(
            "title" to a.title, "structured" to a.structured, "efforts" to l.efforts, "block" to l.block,
            "entries" to tab(l.entries.map { tab(listOf(it.first, it.second)) }),
            "groups" to tab(a.groups.map { g -> obj("label" to g.label, "timeBased" to g.timeBased, "reps" to g.reps.size, "recovery" to g.recovery?.label, "measured" to g.recovery?.measured) }),
            "roles" to tab(a.laps.map { it.role.name }),
            "kinds" to tab(a.recoveryKinds.map { k -> obj("label" to k.label, "measured" to k.measured, "n" to k.laps.size) }),
            "sequence" to tab(a.sequence.toList())
        )
    }

    @Test fun `detection - les 297 seances synthetiques`() {
        val cas = JSONArray(fixture("desktop/core/fixtures/synth.json")).objets()
        assertEquals(297, cas.size)
        for (c in cas) {
            val laps = c.getJSONArray("laps").objets().map(::tour)
            egal(Intervals.analyze(laps)?.let(::resume), c.get("kotlin"), "${c.getString("name")} ${c.getString("mode")} ${c.getInt("seed")}")
        }
    }

    @Test fun `titres Strava`() {
        for (c in JSONArray(fixture("desktop/core/fixtures/stravatitle.json")).objets()) {
            val laps = c.getJSONArray("laps").objets().map(::tour)
            val labels = c.getJSONArray("labels").let { a -> (0 until a.length()).map { a.getString(it) } }
            val titre = StravaTitle.resolve(if (laps.isEmpty()) null else Intervals.analyze(laps), null, StravaTitle.parse(c.getString("title"), c.getString("description"), labels))
            assertEquals(c.getString("name"), c.strOuNull("kotlin"), titre)
        }
    }

    private fun sample(o: JSONObject) = Sample(o.dblOuNull("d"), o.dblOuNull("t"), o.dblOuNull("hr"), o.dblOuNull("speed"), o.dblOuNull("ele"))
    private fun split(s: Split) = obj("km" to s.km, "distance" to s.distance, "duration" to s.duration, "averageHr" to s.averageHr, "elevationGain" to s.elevationGain)

    private fun point(r: JSONArray): Sample {
        val v = (0 until 4).map { if (r.isNull(it)) null else r.getDouble(it) }
        return Sample(v[0], v[1], v[2], null, v[3])
    }

    @Test fun `temps au kilometre - jeux Kotlin et jeux partages`() {
        for (c in JSONObject(fixture("desktop/core/fixtures/charge.json")).getJSONArray("splits").objets()) {
            egal(tab(Splits.compute(c.getJSONArray("samples").objets().map(::sample)).map(::split)), c.getJSONArray("splits"), "splits")
        }
        for (c in JSONArray(partage("splits.json")).objets()) {
            val rangs = c.getJSONArray("samples")
            val samples = (0 until rangs.length()).map { point(rangs.getJSONArray(it)) }
            val obtenu = tab(Splits.compute(samples).map { obj("km" to it.km, "distance" to it.distance, "duration" to it.duration, "hr" to it.averageHr, "gain" to it.elevationGain) })
            egal(obtenu, c.getJSONArray("splits"), c.getString("name"))
        }
    }

    @Test fun `formats partages`() {
        val f = JSONObject(partage("format.json"))
        for (cle in listOf("dec", "ecartsTs")) {
            val cas = f.getJSONArray(cle)
            for (i in 0 until cas.length()) {
                val c = cas.getJSONArray(i)
                assertEquals("dec ${c.getDouble(0)}", c.getString(2), Insights.dec(c.getDouble(0), c.getInt(1)))
            }
        }
    }

    @Test fun `dates partagees avec java time`() {
        val f = JSONObject(partage("dates.json"))
        val add = f.getJSONArray("add")
        for (i in 0 until add.length()) add.getJSONArray(i).let { assertEquals(it.getString(2), LocalDate.parse(it.getString(0)).plusDays(it.getLong(1)).toString()) }
    }

    private fun ligne(o: JSONObject) = ActivityRow(
        o.getLong("id"), o.getString("startLocal"), o.getString("type"), o.dblOuNull("distance"), o.dblOuNull("duration"), o.dblOuNull("averageSpeed"),
        o.dblOuNull("averageHr"), o.dblOuNull("maxHr"), o.dblOuNull("trainingLoad"), o.getString("name"), o.dblOuNull("elevation"),
        intervalTitle = o.strOuNull("intervalTitle"), manualCategory = o.strOuNull("manualCategory"), trimp = o.dblOuNull("trimp"),
        strava = o.optJSONArray("stravaLabels")?.let { a -> StravaActivity("s${o.getLong("id")}", "Run", "Sortie", "", (0 until a.length()).map { a.getString(it) }, o.getString("startLocal"), null, null, null, null, null) }
    )

    private fun jour(o: JSONObject) = DailyRow(
        o.getString("date"),
        o.dblOuNull("restingHr"),
        o.dblOuNull("avgStress"),
        o.dblOuNull("bodyBatteryHigh"),
        o.dblOuNull("sleepSeconds"),
        o.dblOuNull("sleepScore"),
        o.dblOuNull("hrvNight"),
        o.dblOuNull("steps")
    )

    private fun forme(r: Readiness?) = r?.let {
        obj(
            "date" to it.date,
            "score" to it.score,
            "label" to it.label,
            "factors" to tab(
                it.factors.map { f ->
                    obj("key" to f.key, "label" to f.label, "display" to f.display, "note" to f.note, "baselineDisplay" to f.baselineDisplay, "z" to f.z, "value" to f.value, "baseline" to f.baseline, "status" to f.status)
                }
            )
        )
    }

    private fun globale(p: GlobalParts?) = p?.let {
        obj(
            "total" to it.total, "trainingRatio" to it.trainingRatio, "volumeRatio" to it.volumeRatio, "ratio" to it.ratio, "deficit" to it.deficit,
            "unfavorable" to tab(it.unfavorable.map { u -> tab(listOf(u.first, u.second)) }), "hasNight" to it.hasNight, "hasWatch" to it.hasWatch,
            "weekKm" to it.weekKm, "weekSessions" to it.weekSessions, "readiness" to it.readiness
        )
    }

    @Test fun `charge, forme, categories et comparaison depuis la base`() {
        val ref = JSONObject(fixture("desktop/core/fixtures/charge.json"))
        for (c in ref.getJSONArray("charge").objets()) {
            UserRefs.hrMax = c.getInt("hrMax")
            UserRefs.hrRest = c.getInt("hrRest")
            val today = LocalDate.parse(c.getString("today"))
            val db = baseAvec(c.getJSONArray("activities").objets().map(::ligne), c.getJSONArray("daily").objets().map(::jour))
            val acts = db.activities()
            val an = Insights.analyze(db, today)
            egal(obj("rest" to an.refs.rest, "max" to an.refs.max), c.get("refs"), "refs")
            egal(an.weekRef, c.get("weekRef"), "weekRef")
            egal(an.previousWeek, c.get("previousWeek"), "previousWeek")
            egal(tab(an.load.map { obj("date" to it.date, "week" to it.week, "month" to it.month, "fatigue" to it.fatigue, "weekKm" to it.weekKm, "weekSessions" to it.weekSessions, "monthKm" to it.monthKm, "monthSessions" to it.monthSessions) }), c.get("load"), "load")
            egal(forme(an.readiness), c.get("readiness"), "readiness")
            for (x in c.getJSONArray("readinessOn").objets()) egal(forme(an.readinessOn(x.getString("date"), LocalDate.parse(x.getString("date")).minusDays(1).toString())), x.get("r"), "readinessOn ${x.getString("date")}")
            for (x in c.getJSONArray("globalOn").objets()) egal(globale(an.globalPartsOn(x.getString("date"))), x.get("p"), "globalOn ${x.getString("date")}")
            val parId = acts.associateBy { it.id }
            for (x in c.getJSONArray("perActivity").objets()) {
                val a = parId.getValue(x.getLong("id"))
                egal(obj("id" to a.id, "category" to a.category, "loadOf" to an.loadOf(a), "effortOf" to an.effortOf(a), "pointsOf" to an.pointsOf(a), "weekLoadOn" to an.weekLoadOn(a), "globalAfter" to globale(an.globalAfter(a))), x, "séance ${a.id}")
            }
            val cmp = LoadCompare.compute(acts, an, today)
            fun w(l: LoadWindow) = obj("from" to l.from, "to" to l.to, "points" to l.points, "km" to l.km, "sessions" to tab(l.sessions.map { obj("id" to it.activity.id, "category" to it.category, "km" to it.km, "points" to it.points) }))
            val comparaison = c.getJSONObject("compare")
            egal(w(cmp.current), comparaison.get("current"), "semaine")
            egal(tab(cmp.previous.map(::w)), comparaison.get("previous"), "semaines d'avant")
            egal(
                obj("avgPoints" to cmp.avgPoints, "avgKm" to cmp.avgKm, "delta" to cmp.delta, "explanation" to cmp.explanation),
                JSONObject(comparaison.toString()).apply {
                    remove("current")
                    remove("previous")
                    remove("categories")
                },
                "comparaison"
            )
            egal(tab(cmp.categories.map { obj("category" to it.category, "label" to it.label, "count" to it.count, "avgCount" to it.avgCount, "points" to it.points, "avgPoints" to it.avgPoints, "delta" to it.delta) }), comparaison.get("categories"), "types")
        }
    }

    @Test fun `categories et zones de charge`() {
        val ref = JSONObject(fixture("desktop/core/fixtures/charge.json"))
        for (x in ref.getJSONArray("categories").objets()) assertEquals(x.getJSONObject("activity").toString(), x.getString("category"), ligne(x.getJSONObject("activity")).category)
        for (z in ref.getJSONArray("zones").objets()) LoadZones.of(z.getDouble("v")).let { assertEquals(z.getString("label") to z.getInt("index"), it.label to it.index) }
    }

    @Test fun `recup sur 7 nuits`() {
        val cas = JSONArray(fixture("desktop/core/fixtures/recup.json")).objets()
        assertTrue(cas.size >= 14)
        for (c in cas) {
            val w = RecoveryWeeks.of(c.getJSONArray("activities").objets().map(::ligne), c.getJSONArray("daily").objets().map(::jour), LocalDate.parse(c.getString("today")))
            val obtenu = w?.let {
                obj(
                    "state" to it.state, "stateLabel" to it.stateLabel, "score" to it.score, "from" to it.from, "to" to it.to, "period" to it.period,
                    "lines" to tab(it.lines.map { l -> obj("label" to l.label, "value" to l.value, "usual" to l.usual) }), "low" to tab(it.low),
                    "nights" to tab(it.nights.map { n -> obj("date" to n.date, "day" to n.day, "hrv" to n.hrv, "restingHr" to n.restingHr, "sleep" to n.sleep, "low" to n.low) })
                )
            }
            egal(obtenu, c.get("result"), c.getString("name"))
        }
    }
}
