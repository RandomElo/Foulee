package fr.foulee.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.YearReview
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The slides of the year in review, drawn on a 1080 × 1920 image: the same picture on the screen and in the shared file. */
object WrappedArt {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    internal const val MARGIN = 90f
    private const val MIN_CLIMB = 1000.0

    enum class Slide {
        COVER,
        TOTALS,
        COMPARE,
        CLIMB,
        CALORIES,
        DAYS,
        MONTHS,
        SPORTS,
        STREAK,
        RHYTHM,
        ZONES,
        RECORDS,
        BESTS,
        SESSIONS,
        REPS,
        STRENGTH,
        MUSCLES,
        KUDOS,
        TOP_KUDOS,
        FANS,
        PARTNERS,
        SHOES,
        SHAPES,
        LIFETIME,
        PERSONA,
        SUMMARY
    }

    /** The short name under a slide in the grid. */
    fun label(slide: Slide) = when (slide) {
        Slide.COVER -> "Couverture"
        Slide.TOTALS -> "Kilomètres"
        Slide.COMPARE -> "Comparaisons"
        Slide.CLIMB -> "Dénivelé"
        Slide.CALORIES -> "Calories"
        Slide.DAYS -> "Jours actifs"
        Slide.MONTHS -> "Meilleur mois"
        Slide.SPORTS -> "Sports"
        Slide.STREAK -> "Série"
        Slide.RHYTHM -> "Rythme"
        Slide.ZONES -> "Zones"
        Slide.RECORDS -> "Records"
        Slide.BESTS -> "Meilleurs temps"
        Slide.SESSIONS -> "Intensité"
        Slide.REPS -> "Répétitions"
        Slide.STRENGTH -> "Musculation"
        Slide.MUSCLES -> "Muscles"
        Slide.KUDOS -> "Kudos"
        Slide.TOP_KUDOS -> "Top kudos"
        Slide.FANS -> "Supporters"
        Slide.PARTNERS -> "Partenaires"
        Slide.SHOES -> "Chaussures"
        Slide.SHAPES -> "Tracés"
        Slide.LIFETIME -> "Depuis le début"
        Slide.PERSONA -> "Profil"
        Slide.SUMMARY -> "Résumé"
    }

    /** [top] and [bottom] of the background, [ink] the text, [accent] the highlights. */
    internal class Theme(val top: Int, val bottom: Int, val ink: Int, val accent: Int)

    internal fun c(hex: Long) = hex.toInt()

    private val night = Theme(c(0xFF0B1530), c(0xFF1C2F6B), c(0xFFFFFFFF), c(0xFFC8F560))
    private val lime = Theme(c(0xFFD9FA6E), c(0xFFA9E34B), c(0xFF10240B), c(0xFF1F4FD8))
    private val plum = Theme(c(0xFF3A0F52), c(0xFF7A1F78), c(0xFFFFFFFF), c(0xFFFFC24D))
    private val cream = Theme(c(0xFFFFF4DC), c(0xFFFFE3C2), c(0xFF2A1A10), c(0xFFD6336C))
    private val sea = Theme(c(0xFF04343C), c(0xFF0B6E6A), c(0xFFFFFFFF), c(0xFF7CF3D0))
    private val rose = Theme(c(0xFFFF6B8B), c(0xFFB5268F), c(0xFFFFFFFF), c(0xFFFFF27A))

    private fun theme(slide: Slide) = when (slide) {
        Slide.COVER, Slide.ZONES, Slide.STRENGTH, Slide.SHAPES, Slide.SUMMARY -> night
        Slide.TOTALS, Slide.RECORDS, Slide.MUSCLES, Slide.TOP_KUDOS -> lime
        Slide.CALORIES -> cream
        Slide.DAYS, Slide.SESSIONS, Slide.FANS -> plum
        Slide.PARTNERS -> sea
        Slide.SHOES -> night
        Slide.MONTHS, Slide.RHYTHM, Slide.BESTS, Slide.LIFETIME -> cream
        Slide.CLIMB, Slide.SPORTS, Slide.STREAK, Slide.REPS -> sea
        Slide.COMPARE, Slide.KUDOS, Slide.PERSONA -> rose
    }

    /** The slides that have something to say for this year. */
    fun slides(r: YearReview, traces: Int): List<Slide> = Slide.entries.filter {
        when (it) {
            Slide.TOTALS -> whole(r.distance / 1000) != "0"
            Slide.MONTHS -> r.monthDistance.any { d -> whole(d / 1000) != "0" }
            Slide.RECORDS -> r.longest != null || r.fastest != null || r.biggestWeek != null || r.highest != null
            Slide.SESSIONS -> r.intervals + r.competitions > 0
            Slide.SHAPES -> traces >= 4
            Slide.COMPARE -> r.comparisons.isNotEmpty()
            Slide.CLIMB -> r.elevation >= MIN_CLIMB
            Slide.CALORIES -> r.extras.calories != null
            Slide.ZONES -> r.extras.zones != null
            Slide.BESTS -> r.extras.bests.isNotEmpty()
            Slide.REPS -> r.extras.rep != null
            Slide.STRENGTH -> r.extras.strength != null
            Slide.MUSCLES -> r.extras.strength?.muscles?.isNotEmpty() == true
            Slide.KUDOS, Slide.TOP_KUDOS -> r.extras.kudos != null
            Slide.FANS -> r.extras.kudos?.fans?.isNotEmpty() == true
            Slide.PARTNERS -> r.extras.partners.isNotEmpty()
            Slide.SHOES -> r.extras.shoes != null
            Slide.LIFETIME -> r.extras.lifetime.let { l -> l != null && whole(l.distance / 1000) != "0" }
            else -> true
        }
    }

    internal val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
    internal val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    internal val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    internal val months = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")
    internal val monthNames = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")
    private val dayNames = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")

    /** [avatars]: pictures of the fans by address; the initials stand in for the missing ones. */
    fun render(r: YearReview, slide: Slide, name: String?, tracks: List<List<Pair<Double, Double>>>, avatars: Map<String, Bitmap> = emptyMap(), topTrack: List<Pair<Double, Double>>? = null): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val d = Draw(Canvas(bitmap), theme(slide))
        d.background(slide)
        when (slide) {
            Slide.COVER -> d.cover(r, name)
            Slide.TOTALS -> d.totals(r)
            Slide.DAYS -> d.days(r)
            Slide.MONTHS -> d.months(r)
            Slide.SPORTS -> d.sports(r)
            Slide.STREAK -> d.streak(r)
            Slide.RHYTHM -> d.rhythm(r)
            Slide.RECORDS -> d.records(r)
            Slide.SESSIONS -> d.sessions(r)
            Slide.SHAPES -> d.shapes(tracks)
            Slide.PERSONA -> d.persona(r)
            Slide.SUMMARY -> d.summary(r, name)
            Slide.COMPARE -> d.compare(r)
            Slide.CLIMB -> d.climb(r)
            Slide.CALORIES -> d.calories(r)
            Slide.ZONES -> d.zones(r)
            Slide.BESTS -> d.bests(r)
            Slide.REPS -> d.reps(r)
            Slide.STRENGTH -> d.strength(r)
            Slide.MUSCLES -> d.muscles(r)
            Slide.KUDOS -> d.kudos(r)
            Slide.TOP_KUDOS -> d.topKudos(r, topTrack)
            Slide.FANS -> d.fans(r, avatars)
            Slide.PARTNERS -> d.partners(r, avatars)
            Slide.SHOES -> d.shoes(r)
            Slide.LIFETIME -> d.lifetime(r)
        }
        // The signature: on the cover, and discreetly on the last one
        if (slide == Slide.COVER) d.footer(r.year)
        if (slide == Slide.SUMMARY) d.signature()
        return bitmap
    }

    /** The figures under the distance; a missing one is left out rather than shown as zero. */
    internal fun totalRows(r: YearReview) = listOf(hours(r.duration) to "heures", whole(r.elevation) to "m de D+", whole(r.count.toDouble()) to "activités").filter { it.first != "0" }

    /** The figures of the last slide, the unknown ones left out. */
    internal fun summaryFigures(r: YearReview) = listOf(
        Triple(whole(r.distance / 1000), " km", "parcourus"),
        Triple(hours(r.duration), " h", "en mouvement"),
        Triple("${r.activeDays}", "", "jours actifs"),
        Triple(whole(r.elevation), " m", "de dénivelé"),
        Triple("${r.longestStreakWeeks}", " sem.", "d'affilée"),
        Triple("${r.count}", "", "activités")
    ).filter { it.first != "0" }.map { (value, unit, label) -> value + unit to label }

    internal fun whole(v: Double) = String.format(java.util.Locale.FRANCE, "%,d", v.roundToInt())
    internal fun hours(seconds: Double) = whole(seconds / 3600)
    internal fun plural(n: Int, word: String) = "$n $word${if (n > 1) "s" else ""}"

    internal class Draw(val canvas: Canvas, val t: Theme) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun alpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

        fun fill(color: Int): Paint = paint.apply {
            shader = null
            style = Paint.Style.FILL
            this.color = color
        }

        fun stroke(color: Int, width: Float): Paint = paint.apply {
            shader = null
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }

        /** One line, shrunk until it fits [width]. Returns the size used. */
        fun text(value: String, x: Float, y: Float, size: Float, color: Int = t.ink, face: Typeface = black, width: Float = WIDTH - 2 * MARGIN, centre: Boolean = false): Float {
            val p = fill(color)
            p.typeface = face
            p.textSize = size
            var measured = p.measureText(value)
            if (measured > width) {
                p.textSize = size * width / measured
                measured = width
            }
            canvas.drawText(value, if (centre) x - measured / 2 else x, y, p)
            return p.textSize
        }

        /** Words wrapped on at most [lines] lines (the last one ends with an ellipsis), returns the baseline after the last one. */
        fun paragraph(value: String, x: Float, y: Float, size: Float, color: Int = t.ink, face: Typeface = bold, width: Float = WIDTH - 2 * MARGIN, lines: Int = 6): Float {
            paint.typeface = face
            paint.textSize = size
            val wrapped = ArrayList<String>()
            var line = ""
            for (word in value.split(' ')) {
                val next = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(next) > width && line.isNotEmpty()) {
                    wrapped.add(line)
                    line = word
                } else {
                    line = next
                }
            }
            wrapped.add(line)
            val shown = if (wrapped.size <= lines) wrapped else wrapped.take(lines - 1) + "${wrapped[lines - 1]}…"
            shown.forEachIndexed { i, l -> text(l, x, y + i * size * 1.25f, size, color, face, width) }
            return y + shown.size * size * 1.25f
        }

        /** The largest size, [size] at most, at which every value fits [width]: figures side by side keep the same height. */
        fun common(values: List<String>, size: Float, width: Float, face: Typeface = black): Float {
            paint.typeface = face
            paint.textSize = size
            val widest = values.maxOfOrNull { paint.measureText(it) } ?: 0f
            return if (widest > width) size * width / widest else size
        }

        /** Figures in one column, right aligned, their names in another: aligned whatever the size of the numbers. */
        fun table(rows: List<Pair<String, String>>, top: Float, step: Float) {
            val column = 500f
            val size = common(rows.map { it.first }, 112f, column)
            paint.typeface = black
            paint.textSize = size
            val widest = rows.maxOf { paint.measureText(it.first) }
            rows.forEachIndexed { i, (value, label) ->
                val y = top + i * step
                if (i > 0) canvas.drawRect(MARGIN, y - step + 40f, WIDTH - MARGIN, y - step + 43f, fill(alpha(t.ink, 40)))
                paint.typeface = black
                paint.textSize = size
                text(value, MARGIN + widest - paint.measureText(value), y, size, width = column)
                text(label, MARGIN + widest + 40f, y, 50f, face = bold, width = WIDTH - 2 * MARGIN - widest - 40f)
            }
        }

        fun title(value: String) = paragraph(value.replace(" : ", "\u00a0: "), MARGIN, 250f, 84f, face = black)

        fun background(slide: Slide) {
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, 0f, WIDTH * 0.4f, HEIGHT.toFloat(), t.top, t.bottom, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
            paint.shader = null
            val faint = alpha(t.ink, 22)
            when (slide) {
                // Lanes of a running track leaving the frame
                Slide.COVER, Slide.SUMMARY -> for (i in 0..5) {
                    val g = i * 62f
                    canvas.drawRoundRect(RectF(260f - g, 1180f - g, 1420f + g, 1760f + g), 290f + g, 290f + g, stroke(alpha(t.accent, 70 - i * 9), 16f))
                }
                // Rays behind the big figure
                Slide.TOTALS, Slide.PERSONA, Slide.KUDOS -> for (i in 0 until 24) {
                    val a = i * PI / 12
                    val path = Path()
                    path.moveTo(540f, 860f)
                    path.lineTo((540 + 1600 * cos(a)).toFloat(), (860 + 1600 * sin(a)).toFloat())
                    path.lineTo((540 + 1600 * cos(a + PI / 24)).toFloat(), (860 + 1600 * sin(a + PI / 24)).toFloat())
                    path.close()
                    canvas.drawPath(path, fill(faint))
                }
                // Slanted stripes
                Slide.STREAK, Slide.SPORTS, Slide.CLIMB, Slide.ZONES -> for (i in -6..14) canvas.drawLine(i * 140f, HEIGHT + 50f, i * 140f + 700f, -50f, stroke(alpha(t.ink, 14), 46f))
                // Rings in a corner
                else -> for (i in 1..6) canvas.drawCircle(WIDTH.toFloat(), 0f, i * 95f, stroke(faint, 28f))
            }
        }

        fun footer(year: Int) {
            text("FOULÉE", MARGIN, HEIGHT - 80f, 40f, alpha(t.ink, 200))
            val label = "$year"
            paint.textSize = 40f
            paint.typeface = black
            text(label, WIDTH - MARGIN - paint.measureText(label), HEIGHT - 80f, 40f, alpha(t.ink, 200))
        }

        fun signature() = text("foulée", WIDTH / 2f, HEIGHT - 70f, 30f, alpha(t.ink, 90), regular, centre = true)

        fun cover(r: YearReview, name: String?) {
            text(if (name != null) "$name, voici" else "Voici", MARGIN, 420f, 72f, face = bold)
            text("ton année", MARGIN, 540f, 130f)
            text("${r.year}", MARGIN, 920f, 460f, t.accent)
            text("en foulées", MARGIN, 1050f, 96f)
            text("${plural(r.count, "activité")} à revivre", MARGIN, 1150f, 52f, alpha(t.ink, 210), regular)
        }

        /** "+12 % vs 2025" in a pill. */
        private fun versus(value: Double, before: Double?, year: Int, y: Float) {
            if (before == null || before <= 0) return
            val pct = ((value / before - 1) * 100).roundToInt()
            val label = "${if (pct > 0) "+" else ""}$pct % par rapport à ${year - 1}"
            paint.textSize = 44f
            paint.typeface = bold
            val w = paint.measureText(label)
            canvas.drawRoundRect(RectF(MARGIN, y - 62f, MARGIN + w + 56f, y + 26f), 44f, 44f, fill(alpha(t.ink, 30)))
            text(label, MARGIN + 28f, y, 44f, face = bold)
        }

        fun totals(r: YearReview) {
            title("Tu as avalé les kilomètres")
            text(whole(r.distance / 1000), WIDTH / 2f, 800f, 400f, centre = true)
            text("kilomètres", WIDTH / 2f, 920f, 90f, t.accent, centre = true)
            YearReview.distanceStory(r.distance).forEachIndexed { i, line -> text(line, WIDTH / 2f, 1015f + i * 66f, 50f, face = bold, centre = true) }
            versus(r.distance, r.previousDistance, r.year, 1200f)
            table(totalRows(r), 1385f, 160f)
        }

        fun days(r: YearReview) {
            title("Jours où tu t'es bougé")
            text("${r.activeDays}", MARGIN, 690f, 300f, t.accent)
            versus(r.activeDays.toDouble(), r.previousDays?.toDouble(), r.year, 800f)
            // A dot per day, one row per month
            val step = (WIDTH - 2 * MARGIN - 50f) / 31
            val max = r.perDay.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
            for (m in 1..12) {
                val y = 910f + (m - 1) * 66f
                text(months[m - 1], MARGIN, y + 12f, 34f, alpha(t.ink, 190), bold)
                val first = LocalDate.of(r.year, m, 1)
                for (day in 1..first.lengthOfMonth()) {
                    val seconds = r.perDay[first.withDayOfMonth(day)]
                    val x = MARGIN + 50f + (day - 0.5f) * step
                    if (seconds == null) {
                        canvas.drawCircle(x, y, 7f, fill(alpha(t.ink, 55)))
                    } else {
                        canvas.drawCircle(x, y, (step * 0.3f) + (step * 0.2f) * (seconds / max).toFloat(), fill(t.accent))
                    }
                }
            }
        }

        fun months(r: YearReview) {
            title("Ton plus gros mois : ${monthNames[r.bestMonth]}")
            text("${whole(r.monthDistance[r.bestMonth] / 1000)} km", MARGIN, 700f, 220f, t.accent)
            val time = hours(r.monthDuration[r.bestMonth])
            text(if (time == "0") "de course à pied" else "de course à pied · $time h", MARGIN, 800f, 60f, face = bold)
            val max = r.monthDistance.max().coerceAtLeast(1.0)
            val step = (WIDTH - 2 * MARGIN) / 12
            for (m in 0..11) {
                val h = (r.monthDistance[m] / max).toFloat() * 700f
                val x = MARGIN + m * step
                val top = 1620f - h.coerceAtLeast(10f)
                canvas.drawRoundRect(RectF(x + 8f, top, x + step - 8f, 1620f), 24f, 24f, fill(if (m == r.bestMonth) t.accent else alpha(t.ink, 55)))
                text(months[m], x + step / 2, 1690f, 38f, face = bold, centre = true)
            }
        }

        fun sports(r: YearReview) {
            title(if (r.sports.size > 1) "Tes sports" else "Un seul amour")
            var y = 520f
            val max = r.sports.maxOf { it.days }.toFloat()
            r.sports.take(5).forEachIndexed { i, s ->
                text("${i + 1}", MARGIN, y + 70f, 100f, t.accent)
                text(s.label, MARGIN + 120f, y + 30f, 66f, width = WIDTH - 2 * MARGIN - 120f)
                val amount = if (s.distance >= 1000) " · ${whole(s.distance / 1000)} km" else hours(s.duration).takeIf { it != "0" }?.let { " · $it h" } ?: ""
                text("${plural(s.days, "jour")}$amount", MARGIN + 120f, y + 100f, 44f, alpha(t.ink, 220), regular)
                canvas.drawRoundRect(RectF(MARGIN + 120f, y + 135f, WIDTH - MARGIN, y + 157f), 11f, 11f, fill(alpha(t.ink, 40)))
                canvas.drawRoundRect(RectF(MARGIN + 120f, y + 135f, MARGIN + 120f + (WIDTH - 2 * MARGIN - 120f) * (s.days / max), y + 157f), 11f, 11f, fill(t.accent))
                y += 240f
            }
        }

        fun streak(r: YearReview) {
            title("Ta plus belle série")
            text("${r.longestStreakWeeks}", WIDTH / 2f, 960f, 520f, t.accent, centre = true)
            text(if (r.longestStreakWeeks > 1) "semaines d'affilée" else "semaine d'affilée", WIDTH / 2f, 1100f, 80f, centre = true)
            // A chain with one link per week
            val links = r.longestStreakWeeks.coerceAtMost(52)
            for (i in 0 until links) {
                val x = MARGIN + 30f + (i % 13) * 70f
                val y = 1280f + (i / 13) * 84f
                canvas.drawRoundRect(RectF(x - 28f, y - 30f, x + 28f, y + 30f), 18f, 18f, fill(t.accent))
            }
        }

        fun rhythm(r: YearReview) {
            title("Ton jour : le ${r.favouriteDay?.let { dayNames[it.value - 1] } ?: "dimanche"}")
            val max = r.dayCounts.max().coerceAtLeast(1)
            DayOfWeek.entries.forEachIndexed { i, _ ->
                val y = 520f + i * 100f
                text(dayNames[i].take(3), MARGIN, y + 45f, 44f, face = bold, width = 110f)
                val w = (WIDTH - 2 * MARGIN - 250f) * r.dayCounts[i] / max
                canvas.drawRoundRect(RectF(MARGIN + 130f, y, MARGIN + 130f + w.coerceAtLeast(12f), y + 62f), 31f, 31f, fill(if (r.dayCounts[i] == max) t.accent else alpha(t.ink, 60)))
                text("${r.dayCounts[i]}", MARGIN + 150f + w.coerceAtLeast(12f), y + 46f, 40f, face = bold, width = 90f)
            }
            val slot = r.extras.slot ?: return
            text("Ton créneau", MARGIN, 1350f, 52f, face = bold)
            text("${clockHour(slot.from)} – ${clockHour(slot.to)}", MARGIN, 1520f, 160f, t.accent)
            text("${slot.share} % de tes activités commencent là", MARGIN, 1630f, 48f, face = regular)
        }

        /** 930 -> "15h30", 1020 -> "17h". */
        private fun clockHour(minutes: Int) = "${minutes / 60}h" + if (minutes % 60 == 0) "" else "${minutes % 60}".padStart(2, '0')

        fun records(r: YearReview) {
            title("Tes records de l'année")
            val rows = ArrayList<Triple<String, String, String>>()
            fun day(a: ActivityRow) = Fmt.dayMonth(YearReview.dateOf(a))
            r.longest?.let { rows.add(Triple("Sortie la plus longue", Fmt.km(it.distance), day(it))) }
            r.fastest?.let { rows.add(Triple("Meilleure allure (5 km et plus)", Fmt.pace(it.averageSpeed), "${Fmt.km(it.distance)} · ${day(it)}")) }
            r.biggestWeek?.let { rows.add(Triple("Plus grosse semaine", "${whole(it.second / 1000)} km", Fmt.week(it.first))) }
            r.highest?.let { rows.add(Triple("Le plus de dénivelé", "${whole(it.elevation ?: 0.0)} m", day(it))) }
            var y = 480f
            for ((label, value, note) in rows) {
                canvas.drawRoundRect(RectF(MARGIN - 20f, y, WIDTH - MARGIN + 20f, y + 270f), 40f, 40f, fill(alpha(0xFFFFFF, 130)))
                text(label, MARGIN + 20f, y + 70f, 42f, face = bold, width = WIDTH - 2 * MARGIN - 40f)
                text(value, MARGIN + 20f, y + 180f, 110f, t.accent, width = WIDTH - 2 * MARGIN - 40f)
                text(note, MARGIN + 20f, y + 240f, 36f, face = regular, width = WIDTH - 2 * MARGIN - 40f)
                y += 300f
            }
        }

        fun sessions(r: YearReview) {
            title("Côté intensité")
            if (r.intervals > 0) {
                text("${r.intervals}", MARGIN, 700f, 340f, t.accent)
                text(if (r.intervals > 1) "fractionnés" else "fractionné", MARGIN, 810f, 90f)
            }
            if (r.competitions > 0) {
                text("${r.competitions}", MARGIN, 1160f, 240f, t.accent)
                text(if (r.competitions > 1) "compétitions" else "compétition", MARGIN, 1260f, 80f)
            }
            r.favouriteSession?.let { (session, times) ->
                text("Ta séance fétiche, $times fois", MARGIN, 1450f, 46f, face = bold)
                // The recovery, between brackets, stays in one piece
                val kept = Regex("\\([^()]*\\)").replace(session) { it.value.replace(' ', '\u00a0') }
                paragraph(kept, MARGIN, 1550f, 64f, t.accent, black, lines = 4)
            }
        }

        /** The shape of a GPS track, without any map, centred in the box. */
        fun trace(track: List<Pair<Double, Double>>, left: Float, top: Float, width: Float, height: Float, colour: Int, line: Float) {
            val lat0 = track.minOf { it.first }
            val lat1 = track.maxOf { it.first }
            val lon0 = track.minOf { it.second }
            val lon1 = track.maxOf { it.second }
            val kx = cos(lat0 * PI / 180)
            val w = ((lon1 - lon0) * kx).coerceAtLeast(1e-6)
            val h = (lat1 - lat0).coerceAtLeast(1e-6)
            val scale = minOf(width / w, height / h)
            val x0 = left + ((width - w * scale) / 2).toFloat()
            val y0 = top + ((height - h * scale) / 2).toFloat()
            val path = Path()
            track.forEachIndexed { k, p ->
                val x = x0 + ((p.second - lon0) * kx * scale).toFloat()
                val y = y0 + ((lat1 - p.first) * scale).toFloat()
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, stroke(colour, line))
        }

        fun shapes(tracks: List<List<Pair<Double, Double>>>) {
            title("Toutes ces formes, c'est toi")
            // Spread over the whole year, drawn without any map: the shape, not the place
            val shown = if (tracks.size <= 30) tracks else (0 until 30).map { tracks[it * tracks.size / 30] }
            val columns = if (shown.size > 20) 5 else if (shown.size > 9) 4 else 3
            val cell = (WIDTH - 2 * MARGIN) / columns
            val colours = listOf(t.accent, c(0xFFFFFFFF), c(0xFFFF8FB1), c(0xFF7AD3FF))
            shown.forEachIndexed { i, track ->
                trace(track, MARGIN + (i % columns) * cell + cell * 0.12f, 520f + (i / columns) * cell + cell * 0.12f, cell * 0.76f, cell * 0.76f, colours[i % colours.size], 6f)
            }
        }

        fun persona(r: YearReview) {
            text("Cette année, tu es", MARGIN, 420f, 70f, face = bold)
            // A medal with a ribbon
            val ribbon = Path()
            ribbon.moveTo(420f, 900f)
            ribbon.lineTo(350f, 1180f)
            ribbon.lineTo(470f, 1120f)
            ribbon.lineTo(540f, 1220f)
            ribbon.lineTo(610f, 1120f)
            ribbon.lineTo(730f, 1180f)
            ribbon.lineTo(660f, 900f)
            ribbon.close()
            canvas.drawPath(ribbon, fill(alpha(t.ink, 230)))
            canvas.drawCircle(540f, 800f, 260f, fill(t.accent))
            canvas.drawCircle(540f, 800f, 215f, stroke(t.bottom, 14f))
            text("${r.year}", 540f, 850f, 150f, t.bottom, centre = true)
            text(r.persona.name, WIDTH / 2f, 1420f, 130f, centre = true)
            paragraph(r.persona.line, MARGIN, 1530f, 52f, face = regular)
        }

        fun summary(r: YearReview, name: String?) {
            val of = if (name != null && name.first().lowercaseChar() in "aàâeéèêiîoôuy") "d'" else "de "
            text(if (name != null) "L'année $of$name" else "Mon année", MARGIN, 300f, 90f)
            text(r.persona.name, MARGIN, 390f, 56f, t.accent, bold)
            val figures = summaryFigures(r)
            val column = (WIDTH - 2 * MARGIN) / 2
            val size = common(figures.map { it.first }, 120f, column - 50f)
            figures.forEachIndexed { i, (v, label) ->
                val x = MARGIN + (i % 2) * column
                val y = 600f + (i / 2) * 250f
                text(v, x, y, size, width = column - 50f)
                text(label, x, y + 66f, 42f, alpha(t.ink, 200), regular, width = column - 50f)
            }
            YearReview.distanceStory(r.distance).forEachIndexed { i, line -> text(line, MARGIN, 1290f + i * 70f, 52f, t.accent, bold) }
            r.longest?.let { text("Plus longue sortie : ${Fmt.km(it.distance)}", MARGIN, 1480f, 48f, face = bold) }
        }
    }
}
