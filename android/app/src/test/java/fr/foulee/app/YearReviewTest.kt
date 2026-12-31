package fr.foulee.app

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Sample
import fr.foulee.app.domain.PersonalRecords
import fr.foulee.app.domain.YearExtras
import fr.foulee.app.domain.YearReview
import fr.foulee.app.sync.Kudoer
import fr.foulee.app.sync.Shoe
import fr.foulee.app.sync.StravaActivity
import fr.foulee.app.ui.WrappedArt
import java.io.File
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        assertEquals("Matin", r.favouriteMoment)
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

    /** An invented face, drawn: no real picture in the examples. */
    private fun avatar(skin: Long, back: Long): android.graphics.Bitmap {
        val image = android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(image)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(back.toInt())
        paint.color = skin.toInt()
        canvas.drawCircle(100f, 90f, 52f, paint)
        canvas.drawOval(30f, 145f, 170f, 290f, paint)
        paint.color = 0xFF2A1A10.toInt()
        canvas.drawCircle(80f, 82f, 7f, paint)
        canvas.drawCircle(120f, 82f, 7f, paint)
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = 7f
        canvas.drawArc(75f, 85f, 125f, 120f, 20f, 140f, false, paint)
        return image
    }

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

    @Test
    fun sansDonneeLesDiaposSontMasquees() {
        val r = YearReview.of(listOf(run("2026-05-04", 8.0, 2400.0), run("2026-05-11", 8.0, 2400.0), run("2026-05-18", 8.0, 2400.0)), 2026, today)!!
        val hidden = listOf("COMPARE", "CLIMB", "CALORIES", "ZONES", "BESTS", "SESSIONS", "REPS", "STRENGTH", "MUSCLES", "KUDOS", "TOP_KUDOS", "FANS", "PARTNERS", "SHOES", "SHAPES", "LIFETIME")
        assertTrue(WrappedArt.slides(r, 0).none { it.name in hidden })
        // A single giver: the total is told, not a podium
        val one = YearReview.of(listOf(outing(run("2026-05-04", 8.0, 2400.0), listOf(fan(0))), run("2026-05-11", 8.0, 2400.0), run("2026-05-18", 8.0, 2400.0)), 2026, today)!!
        assertTrue(WrappedArt.Slide.KUDOS in WrappedArt.slides(one, 0))
        assertTrue(WrappedArt.Slide.FANS !in WrappedArt.slides(one, 0))
    }

    @Test
    fun meilleurTempsSurUneCourbe() {
        assertEquals(1000 / 4.8, YearExtras.fastest(curve(10_000.0, 4.0), 1000.0)!!, 0.5)
        assertNull(YearExtras.fastest(curve(4000.0, 4.0), 5000.0))
        // A GPS jump is not a record
        assertNull(YearExtras.fastest(listOf(Sample(0.0, 0.0, null, null, null), Sample(1200.0, 30.0, null, null, null)), 1000.0))
    }

    /** Every slide is drawn; with WRAPPED_OUT=<folder> the images are written there to be looked at. */
    @Test
    fun lesDiaposSeDessinent() {
        val list = ArrayList<ActivityRow>()
        var day = LocalDate.of(2025, 1, 2)
        var i = 0
        while (day <= today) {
            val interval = i % 4 == 1
            val row = run(day.toString(), 6.0 + i % 9, (6.0 + i % 9) * 270, title = if (interval) "2 × (6 × 200 m) + 3 × 1000 m (r : 2 min 30)" else null, climb = 60.0 + i % 7 * 90)
            val fans = (0..3).filter { i % (it + 2) != 0 }.map(::fan) + List(i % 17) { Kudoer("x$i-$it", "Autre P.") }
            if (i == 40) list.add(written(day.toString(), 10.0, 2222.0, "10 km des remparts", "Nouveau RP 10 km 37'02", vives))
            if (i == 90) list.add(written(day.toString(), 21.1, 5028.0, "Semi du canal RP", shoe = vives))
            val mates = (0..2).filter { i % (it + 3) == 0 }.map(::fan)
            list.add(outing(row, fans, listOf(300.0, 1500.0, 400.0, 250.0, 60.0), if (day.monthValue == 1) -3.0 else 14.0, mates, if (i % 4 == 0) vives else rondes))
            if (i % 11 == 0) list.add(run(day.toString(), 30.0, 4200.0, type = "cycling"))
            if (i % 3 == 0) list.add(gym(day.toString(), listOf("Pecs triceps", "Dos biceps", "Jambes", "Pecs épaules", "Abdos gainage")[i % 5]))
            day = day.plusDays((2 + i % 3).toLong())
            i++
        }
        val r = YearReview.of(list, 2026, today) { id -> curve(12_000.0, 3.9 + id % 5 * 0.1) }!!
        val tracks = (1..40).map { k -> (0..60).map { 48.0 + 0.01 * sin(it * PI / 30) * (1 + 0.3 * sin(it * k * PI / 90)) to 2.0 + 0.015 * cos(it * PI / 30) * (1 + k % 3 * 0.2) } }
        val out = System.getenv("WRAPPED_OUT")?.let { File(it).apply { mkdirs() } }
        val slides = WrappedArt.slides(r, tracks.size)
        assertEquals(WrappedArt.Slide.entries.size, slides.size)
        // Huge figures, to look at the alignment (WRAPPED_BIG=<folder>)
        System.getenv("WRAPPED_BIG")?.let { folder ->
            val huge = (0..1500).map { run(today.minusDays(it % 700L).toString(), 160.0, 86_000.0, climb = 4800.0) }
            val big = YearReview.of(huge, 2026, today)!!
            File(folder).mkdirs()
            WrappedArt.slides(big, 0).forEach { s ->
                File(folder, "${s.name.lowercase()}.png").outputStream().use { WrappedArt.render(big, s, "Alexandre-Maximilien", emptyList()).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        val colours = listOf(0xFF7A9E7EL, 0xFF5B7DB1L, 0xFFB56576L, 0xFF6D597AL)
        val skins = listOf(0xFFF1C27DL, 0xFFE0AC69L, 0xFFFFDBACL, 0xFFC68642L)
        val avatars = (0..3).associate { "https://exemple.invalid/$it.png" to avatar(skins[it], colours[it]) }
        slides.forEachIndexed { n, s ->
            val image = WrappedArt.render(r, s, "Alex", tracks, avatars, tracks[7])
            assertNotNull(image)
            assertTrue(image.width == WrappedArt.WIDTH && image.height == WrappedArt.HEIGHT)
            if (out != null) File(out, "%02d-%s.png".format(n, s.name.lowercase())).outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
