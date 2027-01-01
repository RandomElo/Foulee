package fr.foulee.app

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Db
import fr.foulee.app.data.Sample
import fr.foulee.app.domain.PersonalRecords
import fr.foulee.app.domain.RewindJson
import fr.foulee.app.domain.YearExtras
import fr.foulee.app.domain.YearReview
import fr.foulee.app.sync.Kudoer
import fr.foulee.app.sync.Shoe
import fr.foulee.app.sync.StravaActivity
import fr.foulee.app.ui.AppState
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YearReviewTest {
    private var next = 1L
    private fun run(date: String, km: Double, seconds: Double, type: String = "running", title: String? = null, climb: Double = 40.0) =
        ActivityRow(next++, "$date 07:30:00", type, km * 1000, seconds, km * 1000 / seconds, null, null, null, "Sortie", climb, intervalTitle = title)

    private val today = LocalDate.of(2026, 12, 31)

    @Test
    fun totauxSerieEtComparaison() {
        val list = listOf(
            run("2025-01-06", 8.0, 2400.0),
            run("2025-06-02", 12.0, 3600.0),
            run("2025-12-29", 5.0, 1500.0),
            run("2026-01-05", 10.0, 3000.0),
            run("2026-01-12", 10.0, 3000.0, title = "5 × 1000 m"),
            run("2026-01-13", 20.0, 6500.0, type = "cycling"),
            run("2026-03-02", 6.0, 1500.0, title = "5 × 1000 m")
        )
        val r = YearReview.of(list, 2026, today)!!
        assertEquals(4, r.count)
        assertEquals(46_000.0, r.distance, 0.1)
        assertEquals(4, r.activeDays)
        // 29 décembre 2025, 5 et 12 janvier 2026 : la semaine d'avant le 1er janvier compte
        assertEquals(3, r.longestStreakWeeks)
        assertEquals(0, r.bestMonth)
        assertEquals("Course à pied", r.sports.first().label)
        assertEquals(10_000.0, r.longest!!.distance!!, 0.1)
        assertEquals("5 × 1000 m" to 2, r.favouriteSession)
        assertEquals(25_000.0, r.previousDistance!!, 0.1)
        assertEquals("Matin", r.favouriteMoment!!)
    }

    @Test
    fun `the biggest month is the one with the most kilometres run`() {
        val list = listOf(run("2026-01-05", 10.0, 3000.0), run("2026-01-06", 40.0, 7200.0, type = "cycling"), run("2026-11-02", 12.0, 3600.0)) +
            (10..20).map { gym("2026-01-$it", "Pecs") }
        val r = YearReview.of(list, 2026, today)!!
        assertEquals(10, r.bestMonth)
        assertEquals(12_000.0, r.monthDistance[10], 0.1)
        assertEquals(10_000.0, r.monthDistance[0], 0.1)
        assertEquals(3000.0, r.monthDuration[0], 0.1)
    }

    @Test
    fun anneeTropCourteOuSansHistorique() {
        val list = listOf(run("2026-05-04", 8.0, 2400.0), run("2026-05-11", 8.0, 2400.0))
        assertNull(YearReview.of(list, 2026, today))
        val three = list + run("2026-05-18", 8.0, 2400.0)
        assertNull(YearReview.of(three, 2026, today)!!.previousDistance)
        assertEquals(listOf(2026), YearReview.years(three))
    }

    private fun outing(row: ActivityRow, fans: List<Kudoer>?, zones: List<Double>? = null, temperature: Double? = null, partners: List<Kudoer>? = null, shoe: Shoe? = null) = ActivityRow(
        row.id, row.startLocal, row.type, row.distance, row.duration, row.averageSpeed, null, null, null, row.name, row.elevation, hrZones = zones, intervalTitle = row.intervalTitle,
        minTemperature = temperature, calories = row.duration!! / 5, strava = StravaActivity("s${row.id}", "Run", "Sortie longue en forêt", "", emptyList(), row.startLocal, row.duration, row.duration, row.distance, row.elevation, null, kudoers = fans, partners = partners, shoe = shoe)
    )

    private fun fan(id: Int) = Kudoer("$id", listOf("Camille D.", "Sacha M.", "Noa B.", "Lou R.")[id], "https://exemple.invalid/$id.png")

    private fun gym(date: String, name: String) = ActivityRow(next++, "$date 18:00:00", "strength_training", null, 3300.0, null, null, null, null, name, null, calories = 280.0)

    @Test
    fun musculationEtMusclesNommes() {
        val list = listOf(gym("2026-01-05", "Pecs triceps"), gym("2026-01-07", "Dos biceps"), gym("2026-02-02", "PECTORAUX et épaules"), gym("2026-02-04", "Musculation"))
        val strength = YearReview.of(list, 2026, today)!!.extras.strength!!
        assertEquals(4, strength.sessions)
        assertEquals(2, strength.weeks)
        assertEquals(listOf(2, 2), strength.months.take(2))
        assertEquals(listOf("Pectoraux" to 2), strength.muscles)
    }

    private val vives = Shoe("v", "Zéphyr Carbone 2", 412.0)
    private val rondes = Shoe("r", "Nuage Trail 5", 1240.0)

    private fun written(date: String, km: Double, seconds: Double, title: String, description: String = "", shoe: Shoe? = null) = ActivityRow(
        next++, "$date 10:00:00", "running", km * 1000, seconds, null, null, null, null, "Course", null,
        strava = StravaActivity("s$next", "Run", title, description, emptyList(), "$date 10:00:00", seconds, seconds, km * 1000, null, null, shoe = shoe)
    )

    @Test
    fun recordsEcritsParEloi() {
        val records = PersonalRecords.find(
            listOf(
                written("2025-03-01", 5.02, 1030.0, "Corrida RP 5 km"),
                written("2026-03-01", 5.01, 1008.0, "Foulées du lac", "Nouveau RP !"),
                written("2026-04-01", 10.3, 2300.0, "Les 10 km de Vincennes", "RP 10k 37'02 (3'42 / km)"),
                written("2026-05-01", 21.2, 5100.0, "Nouveau RP semi 1h23'48"),
                written("2026-06-01", 12.0, 3600.0, "Sortie", "RP 1 km"),
                written("2026-07-01", 5.0, 900.0, "Pas de RP sur 5 km aujourd'hui"),
                written("2026-08-01", 5.0, 950.0, "RPE 8 sur 5 km")
            )
        )
        assertEquals(listOf("5 km" to 1008.0, "10 km" to 2222.0, "Semi" to 5028.0), records.map { it.label to it.seconds })
        assertEquals("Foulées du lac", records.first().name)
    }

    @Test
    fun creneauLePlusParlant() {
        // Half of the starts within one hour: the narrowest window is enough
        val tight = YearExtras.slot(listOf(930, 940, 950, 480, 1200, 700))!!
        assertEquals(60, tight.to - tight.from)
        assertTrue(listOf(930, 940, 950).all { it in tight.from until tight.to })
        assertEquals(50, tight.share)
        val spread = YearExtras.slot(listOf(420, 600, 780, 960, 1140))!!
        assertEquals(210, spread.to - spread.from)
        assertEquals(40, spread.share)
        assertNull(YearExtras.slot(emptyList()))
    }

    @Test
    fun partenairesEtChaussures() {
        val list = listOf(
            written("2026-02-02", 10.0, 2222.0, "RP 10 km", shoe = vives),
            written("2026-02-09", 12.0, 3600.0, "Sortie", shoe = rondes),
            written("2026-02-16", 8.0, 2400.0, "Sortie", shoe = rondes),
            written("2026-02-23", 8.0, 2400.0, "Sortie", shoe = Shoe.NONE)
        )
        val shoes = YearReview.of(list, 2026, today)!!.extras.shoes!!
        assertEquals(listOf("Nuage Trail 5" to 20.0, "Zéphyr Carbone 2" to 10.0), shoes.pairs.map { it.name to it.yearKm })
        assertEquals(listOf("10 km" to "Zéphyr Carbone 2"), shoes.records.map { it.label to it.shoe })
        val together = list.mapIndexed { i, a -> outing(a, emptyList(), partners = listOf(fan(0)) + if (i < 2) listOf(fan(1)) else emptyList()) }
        assertEquals(listOf("Camille D." to 4, "Sacha M." to 2), YearReview.of(together, 2026, today)!!.extras.partners.map { it.name to it.count })
    }

    /** A curve run at a steady [speed], with a faster kilometre from 2 km. */
    private fun curve(metres: Double, speed: Double): List<Sample> {
        var t = 0.0
        return (0..600).map { i ->
            val d = metres * i / 600
            if (i > 0) t += metres / 600 / (if (d > 2000 && d <= 3000) speed * 1.2 else speed)
            Sample(d, t, null, null, null)
        }
    }

    @Test
    fun kudosFansEtFractionnePrefere() {
        val list = listOf(
            outing(run("2026-02-02", 10.0, 3000.0, title = "2 × (6 × 200 m) + 3 × 1000 m (r : 2 min 30)"), listOf(fan(0), fan(1))),
            outing(run("2026-02-09", 8.0, 2400.0, title = "10 × 200 m (r : 1 min)"), listOf(fan(0), fan(1), fan(2), fan(3))),
            outing(run("2026-02-16", 9.0, 2700.0), listOf(fan(0))),
            run("2026-02-23", 9.0, 2700.0)
        )
        val extras = YearReview.of(list, 2026, today)!!.extras
        val kudos = extras.kudos!!
        assertEquals(7, kudos.total)
        assertEquals(3, kudos.read)
        assertEquals(4, kudos.topCount)
        assertEquals(listOf("Camille D." to 3, "Sacha M." to 2, "Lou R." to 1), kudos.fans.map { it.name to it.count })
        assertEquals("200 m", extras.rep!!.label)
        assertEquals(22, extras.rep!!.reps)
        assertEquals(2, extras.rep!!.sessions)
        assertEquals(listOf("3 min" to 1, "400 m" to 5, "300 m" to 5), YearExtras.efforts("3 min + 5 × (400 m + 300 m)"))
        assertEquals(listOf("3 min 30" to 6), YearExtras.efforts("6 × 3 min 30 (r : 1 min)"))
    }

    private fun json(r: YearReview) = RewindJson.of(r, null, emptyList())

    private fun JSONObject.none(vararg keys: String) = keys.forEach { assertFalse(it, has(it)) }

    @Test
    fun `without data the page is given nothing to show`() {
        val r = YearReview.of(listOf(run("2026-05-04", 8.0, 2400.0), run("2026-05-11", 8.0, 2400.0), run("2026-05-18", 8.0, 2400.0)), 2026, today)!!
        val out = json(r)
        out.none("avant", "zones", "fractio", "competitions", "repetition", "muscu", "muscles", "kudos", "topSortie", "fans", "partenaires", "chaussuresRecords", "total")
        assertEquals(0, out.getJSONArray("temps").length())
        assertEquals(0, out.getJSONArray("chaussures").length())
        assertEquals(0, out.getJSONArray("traces").length())
        // A single giver: the total is told, not a podium
        val one = json(YearReview.of(listOf(outing(run("2026-05-04", 8.0, 2400.0), listOf(fan(0))), run("2026-05-11", 8.0, 2400.0), run("2026-05-18", 8.0, 2400.0)), 2026, today)!!)
        assertTrue(one.has("kudos"))
        one.none("fans")
    }

    @Test
    fun anneeParDefaut() {
        val january = LocalDate.of(2027, 1, 1)
        assertEquals(2026, YearReview.defaultYear(listOf(2027, 2026, 2025), january))
        assertEquals(2025, YearReview.defaultYear(listOf(2025), january))
        assertEquals(2027, YearReview.defaultYear(listOf(2027), january))
        assertEquals(2027, YearReview.defaultYear(listOf(2027, 2026), LocalDate.of(2027, 2, 1)))
        assertEquals(2026, YearReview.defaultYear(emptyList(), january))
    }

    private fun bare(date: String, time: String = "07:30:00", type: String = "running", km: Double? = 8.0, seconds: Double? = 2400.0, climb: Double? = null) =
        ActivityRow(next++, "$date $time".trim(), type, km?.times(1000), seconds, null, null, null, null, "Sortie", climb)

    private fun reviewOf(list: List<ActivityRow>) = YearReview.of(list, 2026, today)!!

    @Test
    fun heureMasqueeOuVide() {
        val r = reviewOf(listOf(bare("2026-05-04", "00:00:00"), bare("2026-05-11", "00:00:00"), bare("2026-05-18", "")))
        assertNull(r.extras.slot)
        assertNull(r.favouriteMoment)
        assertTrue(r.momentCounts.isEmpty())
        // Only the known starts count in the share
        val mixed = reviewOf(listOf(bare("2026-05-04", "00:00:00"), bare("2026-05-11", "18:00:00"), bare("2026-05-18", "18:10:00")))
        assertEquals(100, mixed.extras.slot!!.share)
    }

    @Test
    fun deniveleCaloriesCoeurTracesAbsents() {
        val r = reviewOf(listOf(bare("2025-01-06"), bare("2025-05-04"), bare("2026-05-04"), bare("2026-05-11", climb = 0.0), bare("2026-05-18")))
        val out = json(r)
        out.none("zones")
        assertEquals(0, out.getInt("dplus"))
        assertEquals(0, out.getJSONArray("temps").length())
        assertEquals(0, out.getJSONArray("traces").length())
        // No figure from the watch: estimated
        assertEquals(r.count, r.extras.calories!!.estimated)
        assertNull(r.highest)
        assertNull(r.fastest)
        assertFalse(out.getJSONObject("avant").has("dplus"))
    }

    @Test
    fun distanceEtDureeAbsentes() {
        val gyms = listOf("2025-01-06", "2025-02-03", "2026-05-04", "2026-05-11", "2026-05-18").map { bare(it, type = "strength_training", km = null) }
        val r = reviewOf(gyms)
        val out = json(r)
        assertEquals(0, out.getInt("km"))
        assertEquals(0, out.getJSONArray("records").length())
        out.none("total")
        assertNull(r.longest)
        assertNull(r.biggestWeek)
        assertFalse(out.getJSONObject("avant").has("km"))
        val timeless = reviewOf(listOf("2026-05-04", "2026-05-11", "2026-05-18").map { bare(it, seconds = null) })
        // The biggest month is told in kilometres: it stays without durations
        assertTrue(timeless.monthDistance.any { it > 0 })
        assertEquals(0, json(timeless).getInt("h"))
    }

    @Test
    fun sansCompteGarminLeBilanVientDuServeurStrava() {
        val context = RuntimeEnvironment.getApplication()
        val outings = listOf("2026-03-02", "2026-03-09", "2026-03-16").mapIndexed { i, day ->
            StravaActivity("${100 + i}", "Run", "Sortie", "", emptyList(), "$day 00:00:00", 3000.0, 3000.0, 10_000.0, null, null)
        }
        Db(context).upsertStrava(outings)
        val state = AppState(context)
        assertTrue(!state.loggedIn)
        state.showLocal()
        val snap = state.snapshot!!
        assertTrue(snap.activities.isEmpty())
        val r = reviewOf(snap.activities + snap.stravaOnly)
        assertEquals(3, r.count)
        val out = json(r)
        out.none("zones", "kudos")
        assertEquals(0, out.getInt("dplus"))
        assertEquals(0, out.getJSONArray("temps").length())
        assertEquals(0, out.getJSONArray("chaussures").length())
        assertEquals(0, out.getJSONArray("traces").length())
    }

    private fun bare(id: Long, date: String, type: String, km: Double?, seconds: Double?, calories: Double? = null, time: String = "07:30:00") =
        ActivityRow(id, "$date $time", type, km?.let { it * 1000 }, seconds, null, null, null, null, "Sortie", null, calories = calories)

    @Test
    fun toutesLesActivitesComptentDansLesCalories() {
        val list = listOf(
            bare(1, "2026-03-02", "running", 10.0, 3000.0, calories = 650.0),
            bare(2, "2026-03-09", "running", 10.0, 3000.0),
            bare(3, "2026-03-16", "strength_training", null, 3600.0),
            bare(-4, "2026-03-23", "cycling", 30.0, 3600.0),
            bare(5, "2026-03-30", "other", null, null)
        )
        val calories = YearReview.of(list, 2026, today, weightKg = 60.0)!!.extras.calories!!
        // 650 read, then 10 km x 60 kg, then MET 5 and 7.5 for one hour of 60 kg; nothing to start from for the last one
        assertEquals(650.0 + 600.0 + 300.0 + 450.0, calories.total, 0.1)
        assertEquals(4, calories.count)
        assertEquals(3, calories.estimated)
    }

    @Test
    fun uneSeanceVueParLesDeuxSourcesNeComptePasDeuxFois() {
        val list = listOf(
            bare(1, "2026-03-02", "running", 10.0, 3000.0),
            bare(-2, "2026-03-02", "running", 10.0, 2900.0, time = "07:35:00"),
            bare(-3, "2026-03-02", "strength_training", null, 3600.0, time = "18:00:00"),
            bare(4, "2026-03-09", "running", 10.0, 3000.0)
        )
        val r = YearReview.of(list, 2026, today)!!
        assertEquals(3, r.count)
        assertEquals(20_000.0, r.distance, 0.1)
        assertEquals(1, r.extras.strength!!.sessions)
    }

    @Test
    fun meilleurTempsSurUneCourbe() {
        assertEquals(1000 / 4.8, YearExtras.fastest(curve(10_000.0, 4.0), 1000.0)!!, 0.5)
        assertNull(YearExtras.fastest(curve(4000.0, 4.0), 5000.0))
        // A GPS jump is not a record
        assertNull(YearExtras.fastest(listOf(Sample(0.0, 0.0, null, null, null), Sample(1200.0, 30.0, null, null, null)), 1000.0))
    }
}
