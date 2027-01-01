package fr.foulee.app.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import fr.foulee.app.domain.Fan
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.YearReview
import fr.foulee.app.ui.WrappedArt.Draw
import fr.foulee.app.ui.WrappedArt.HEIGHT
import fr.foulee.app.ui.WrappedArt.MARGIN
import fr.foulee.app.ui.WrappedArt.WIDTH
import fr.foulee.app.ui.WrappedArt.black
import fr.foulee.app.ui.WrappedArt.bold
import fr.foulee.app.ui.WrappedArt.c
import fr.foulee.app.ui.WrappedArt.hours
import fr.foulee.app.ui.WrappedArt.monthNames
import fr.foulee.app.ui.WrappedArt.months
import fr.foulee.app.ui.WrappedArt.plural
import fr.foulee.app.ui.WrappedArt.regular
import fr.foulee.app.ui.WrappedArt.whole

/* The slides beyond the totals of the year. Each is only drawn when its data exists (see WrappedArt.slides). */

private const val FULL = WIDTH - 2 * MARGIN
private const val EIFFEL = 330.0

/** Junk food and its rough energy for one of each (kcal): four of them are drawn at random to picture the total. */
private val foods = listOf(
    Triple("Big Mac", "Big Mac", 500), Triple("portion de frites", "portions de frites", 330), Triple("kebab", "kebabs", 900),
    Triple("pizza entière", "pizzas entières", 850), Triple("tacos", "tacos", 1100), Triple("boîte de 6 nuggets", "boîtes de 6 nuggets", 260),
    Triple("hot-dog", "hot-dogs", 300), Triple("pain au chocolat", "pains au chocolat", 270), Triple("croissant", "croissants", 230),
    Triple("donut", "donuts", 250), Triple("cookie", "cookies", 220), Triple("crêpe au Nutella", "crêpes au Nutella", 300),
    Triple("pot de glace", "pots de glace", 1100), Triple("tablette de chocolat", "tablettes de chocolat", 540),
    Triple("paquet de chips", "paquets de chips", 800), Triple("pot de Nutella", "pots de Nutella", 2150), Triple("canette de soda", "canettes de soda", 140)
)

/** Drawn once per launch, so a slide stays the same between what is shown and what is shared. */
private val foodSeed = kotlin.random.Random.nextInt()
private val zoneNames = listOf("Très facile", "Endurance", "Tempo", "Seuil", "Maximum")

/** Violet, green, yellow, orange, red: from the easiest to the hardest. */
private val zoneColours = listOf(c(0xFFB18CFF), c(0xFF5BE37D), c(0xFFFFE45C), c(0xFFFF9F43), c(0xFFFF4D4D))

internal fun Draw.compare(r: YearReview) {
    title("Face à ${r.year - 1}")
    val rows = r.comparisons
    val size = common(rows.flatMap { listOf(whole(it.second), whole(it.third)) }, 46f, 150f)
    rows.forEachIndexed { i, (label, now, before) ->
        val y = 440f + i * 320f
        text(label, MARGIN, y, 52f, face = bold)
        val max = maxOf(now, before).coerceAtLeast(1.0)
        listOf(r.year to now, r.year - 1 to before).forEachIndexed { k, (year, value) ->
            val top = y + 30f + k * 110f
            val colour = if (k == 0) t.accent else alpha(t.ink, 90)
            val w = ((FULL - 300f) * value / max).toFloat().coerceAtLeast(14f)
            text("$year", MARGIN, top + 62f, 40f, face = bold, width = 110f)
            canvas.drawRoundRect(RectF(MARGIN + 120f, top + 10f, MARGIN + 120f + w, top + 82f), 36f, 36f, fill(colour))
            text(whole(value), MARGIN + 138f + w, top + 62f, size, width = FULL - 138f - w)
        }
    }
}

internal fun Draw.climb(r: YearReview) {
    title("Tout ce que tu as grimpé")
    text("${whole(r.elevation)} m", MARGIN, 700f, 220f, t.accent)
    val towers = r.elevation.toInt() / EIFFEL.toInt()
    text("soit ${whole(towers.toDouble())} fois la tour Eiffel", MARGIN, 810f, 60f, face = bold)
    // Two ridges
    listOf(1250f to 70, 1450f to 150).forEachIndexed { k, (base, a) ->
        val path = Path()
        path.moveTo(0f, HEIGHT.toFloat())
        val heights = if (k == 0) listOf(100f, -240f, 20f, -130f, 60f, -300f, 40f) else listOf(120f, 0f, -170f, 70f, -90f, 110f, -20f)
        heights.forEachIndexed { i, h -> path.lineTo(i * WIDTH / 6f, base + h) }
        path.lineTo(WIDTH.toFloat(), HEIGHT.toFloat())
        path.close()
        canvas.drawPath(path, fill(alpha(t.accent, a)))
    }
}

internal fun Draw.calories(r: YearReview) {
    val calories = r.extras.calories ?: return
    title("Ce que tu as brûlé")
    // A flame
    val path = Path()
    path.moveTo(540f, 420f)
    path.cubicTo(560f, 560f, 760f, 640f, 740f, 840f)
    path.cubicTo(730f, 980f, 640f, 1050f, 540f, 1050f)
    path.cubicTo(420f, 1050f, 330f, 960f, 340f, 830f)
    path.cubicTo(345f, 740f, 400f, 690f, 430f, 640f)
    path.cubicTo(440f, 720f, 480f, 750f, 500f, 750f)
    path.cubicTo(470f, 640f, 480f, 520f, 540f, 420f)
    path.close()
    canvas.drawPath(path, fill(t.accent))
    text(whole(calories.total), WIDTH / 2f, 1360f, 260f, centre = true)
    text("kilocalories", WIDTH / 2f, 1480f, 90f, t.accent, centre = true)
    text("soit, au choix", WIDTH / 2f, 1575f, 44f, alpha(t.ink, 190), regular, centre = true)
    foods.shuffled(kotlin.random.Random(foodSeed + r.year)).take(4).forEachIndexed { i, (one, many, kcal) ->
        val n = Math.round(calories.total / kcal)
        val x = WIDTH / 2f + if (i % 2 == 0) -250f else 250f
        val y = 1660f + (i / 2) * 85f
        text("${whole(n.toDouble())} ${if (n > 1) many else one}", x, y, 46f, face = bold, width = 470f, centre = true)
    }
    val estimated = if (calories.estimated > 0) ", dont ${plural(calories.estimated, "estimée")}" else ""
    text("sur ${plural(calories.count, "activité")}$estimated", WIDTH / 2f, 1850f, 40f, alpha(t.ink, 190), regular, centre = true)
}

internal fun Draw.zones(r: YearReview) {
    val zones = r.extras.zones ?: return
    val main = zones.indices.maxBy { zones[it] }
    title("Ton cœur a surtout battu en ${zoneNames[main].lowercase()}")
    val total = zones.sum()
    zones.forEachIndexed { i, seconds ->
        val y = 620f + i * 210f
        text("Z${i + 1} · ${zoneNames[i]}", MARGIN, y, 46f, zoneColours[i], bold)
        val w = ((FULL - 220f) * seconds / zones.max()).toFloat().coerceAtLeast(20f)
        canvas.drawRoundRect(RectF(MARGIN, y + 30f, MARGIN + w, y + 110f), 40f, 40f, fill(zoneColours[i]))
        text("${Math.round(seconds * 100 / total)} %", MARGIN + w + 24f, y + 90f, 56f, width = FULL - w - 24f)
    }
}

internal fun Draw.bests(r: YearReview) {
    title("Tes meilleurs temps")
    val bests = r.extras.bests
    val step = minOf(290f, 1330f / bests.size)
    val size = common(bests.map { Fmt.clock(it.seconds) }, 110f, FULL - 340f)
    bests.forEachIndexed { i, best ->
        val y = 420f + i * step
        canvas.drawRoundRect(RectF(MARGIN - 20f, y, WIDTH - MARGIN + 20f, y + step - 24f), 36f, 36f, fill(alpha(0xFFFFFF, if (best.record) 190 else 120)))
        val middle = y + (step - 24f) / 2
        text(best.label, MARGIN + 20f, middle - 8f, 58f, width = 260f)
        if (best.record) {
            canvas.drawRoundRect(RectF(MARGIN + 20f, middle + 14f, MARGIN + 110f, middle + 66f), 26f, 26f, fill(t.accent))
            text("RP", MARGIN + 65f, middle + 53f, 36f, t.top, centre = true)
        } else {
            text("entraînement", MARGIN + 20f, middle + 52f, 32f, face = regular, width = 260f)
        }
        text(Fmt.clock(best.seconds), MARGIN + 310f, middle + 12f, size, t.accent, width = FULL - 330f)
        paragraph("${Fmt.dayMonth(best.date)} ${best.date.year} · ${best.name}", MARGIN + 310f, middle + 70f, 34f, width = FULL - 330f, lines = 1)
    }
}

internal fun Draw.reps(r: YearReview) {
    val rep = r.extras.rep ?: return
    title("Ton fractionné préféré")
    text(rep.label, WIDTH / 2f, 820f, 330f, t.accent, centre = true)
    text(plural(rep.reps, "répétition"), WIDTH / 2f, 990f, 90f, centre = true)
    text("réparties sur ${plural(rep.sessions, "séance")}", WIDTH / 2f, 1080f, 52f, face = regular, centre = true)
    // One tick per repetition, a track of them
    val shown = rep.reps.coerceAtMost(200)
    for (i in 0 until shown) {
        val x = MARGIN + (i % 20) * (FULL / 20)
        val y = 1220f + (i / 20) * 55f
        canvas.drawRoundRect(RectF(x + 12f, y, x + 33f, y + 40f), 10f, 10f, fill(t.accent))
    }
}

internal fun Draw.strength(r: YearReview) {
    val gym = r.extras.strength ?: return
    title("Côté salle")
    text("${gym.sessions}", MARGIN, 700f, 320f, t.accent)
    text(if (gym.sessions > 1) "séances de muscu" else "séance de muscu", MARGIN, 810f, 80f)
    val average = Math.round(gym.duration / gym.sessions / 60)
    val time = if (gym.duration >= 3600) "${hours(gym.duration)} h au total · " else ""
    if (average > 0) text("$time$average min en moyenne", MARGIN, 920f, 48f, face = regular)
    text("au moins une séance ${plural(gym.weeks, "semaine")} dans l'année", MARGIN, 990f, 48f, face = regular)
    val max = gym.months.max().coerceAtLeast(1)
    val step = FULL / 12
    gym.months.forEachIndexed { m, count ->
        val x = MARGIN + m * step
        val top = 1660f - (500f * count / max).coerceAtLeast(10f)
        canvas.drawRoundRect(RectF(x + 8f, top, x + step - 8f, 1660f), 24f, 24f, fill(if (count == max) t.accent else alpha(t.ink, 55)))
        if (count > 0) text("$count", x + step / 2, top - 18f, 34f, face = bold, centre = true)
        text(months[m], x + step / 2, 1730f, 38f, face = bold, centre = true)
    }
}

internal fun Draw.muscles(r: YearReview) {
    val muscles = r.extras.strength?.muscles ?: return
    title("Ce que tu as le plus travaillé")
    text(muscles.first().first, MARGIN, 640f, 180f, t.accent)
    muscles.forEachIndexed { i, (label, count) ->
        val y = 800f + i * 190f
        text(label, MARGIN, y, 52f, face = bold)
        val w = ((FULL - 300f) * count / muscles.first().second).coerceAtLeast(20f)
        canvas.drawRoundRect(RectF(MARGIN, y + 30f, MARGIN + w, y + 100f), 35f, 35f, fill(if (i == 0) t.accent else alpha(t.ink, 70)))
        text(plural(count, "séance"), MARGIN + w + 24f, y + 82f, 44f, width = FULL - w - 24f)
    }
}

/** A star: the sign of a kudos here. */
private fun Draw.star(x: Float, y: Float, radius: Float, colour: Int) {
    val path = Path()
    for (i in 0 until 10) {
        val a = Math.PI * i / 5 - Math.PI / 2
        val length = if (i % 2 == 0) radius else radius * 0.45f
        val px = x + (length * Math.cos(a)).toFloat()
        val py = y + (length * Math.sin(a)).toFloat()
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    canvas.drawPath(path, fill(colour))
}

internal fun Draw.kudos(r: YearReview) {
    val kudos = r.extras.kudos ?: return
    title("On t'a applaudi")
    star(WIDTH / 2f, 610f, 170f, t.accent)
    text(whole(kudos.total.toDouble()), WIDTH / 2f, 1140f, 360f, centre = true)
    text("kudos reçus", WIDTH / 2f, 1270f, 90f, t.accent, centre = true)
    val average = String.format(java.util.Locale.FRANCE, "%.1f", kudos.total.toDouble() / kudos.read)
    text("$average par sortie, sur ${plural(kudos.read, "sortie")}", WIDTH / 2f, 1400f, 48f, face = regular, centre = true)
}

internal fun Draw.topKudos(r: YearReview, track: List<Pair<Double, Double>>?) {
    val kudos = r.extras.kudos ?: return
    title("Ta sortie la plus applaudie")
    text("${kudos.topCount}", MARGIN, 720f, 260f, t.accent)
    text("kudos", MARGIN, 820f, 80f)
    val name = kudos.top.strava?.name?.takeIf { it.isNotBlank() } ?: kudos.top.name
    val after = paragraph(name, MARGIN, 960f, 68f, face = black, lines = 3)
    val distance = kudos.top.distance?.takeIf { it > 0 }?.let { " · ${Fmt.km(it)}" } ?: ""
    text("${Fmt.dayMonth(YearReview.dateOf(kudos.top))}$distance", MARGIN, after + 10f, 48f, face = regular)
    if (track != null && track.size > 1) {
        val top = after + 80f
        trace(track, MARGIN + 40f, top + 40f, FULL - 80f, 1760f - top - 80f, t.accent, 12f)
    }
}

/** "Camille D." -> "CD". */
private fun initials(name: String) = name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }

/** A round picture of the athlete, ringed in the colour of the medal; initials without a picture. */
private fun Draw.face(fan: Fan, picture: Bitmap?, x: Float, y: Float, radius: Float, medal: Int) {
    canvas.drawCircle(x, y, radius + 12f, fill(medal))
    canvas.drawCircle(x, y, radius, fill(t.bottom))
    if (picture == null) {
        text(initials(fan.name), x, y + radius * 0.3f, radius * 0.85f, centre = true, width = radius * 1.6f)
        return
    }
    val side = minOf(picture.width, picture.height)
    val source = Rect((picture.width - side) / 2, (picture.height - side) / 2, (picture.width + side) / 2, (picture.height + side) / 2)
    canvas.save()
    canvas.clipPath(Path().apply { addCircle(x, y, radius, Path.Direction.CW) })
    canvas.drawBitmap(picture, source, RectF(x - radius, y - radius, x + radius, y + radius), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    canvas.restore()
}

internal fun Draw.fans(r: YearReview, avatars: Map<String, Bitmap>) {
    title("Tes plus grands fans")
    podium(r.extras.kudos?.fans ?: return, avatars) { "$it kudos" }
}

internal fun Draw.partners(r: YearReview, avatars: Map<String, Bitmap>) {
    title("Ceux avec qui tu as le plus couru")
    podium(r.extras.partners, avatars) { plural(it, "sortie") }
}

/** Three athletes on their steps, [amount] writing what each one is there for. */
private fun Draw.podium(fans: List<Fan>, avatars: Map<String, Bitmap>, amount: (Int) -> String) {
    val medals = listOf(c(0xFFFFC24D), c(0xFFD8DEE9), c(0xFFE09A6B))
    // Confetti, always at the same places
    for (i in 0 until 60) {
        val x = (i * 397 % WIDTH).toFloat()
        val y = 380f + (i * 613 % 520)
        canvas.drawCircle(x, y, 5f + i % 3 * 4f, fill(alpha(medals[i % 3], 90)))
    }
    // First in the middle and highest, second on the left, third on the right
    val centres = listOf(WIDTH / 2f, 225f, WIDTH - 225f)
    val tops = listOf(1180f, 1330f, 1420f)
    fans.forEachIndexed { i, fan ->
        val x = centres[i]
        val top = tops[i]
        val radius = if (i == 0) 145f else 115f
        canvas.drawRoundRect(RectF(x - 150f, top, x + 150f, 1780f), 36f, 36f, fill(alpha(t.ink, if (i == 0) 55 else 35)))
        text("${i + 1}", x, top + 210f, 190f, medals[i], centre = true)
        text(amount(fan.count), x, top + 300f, 46f, face = bold, width = 270f, centre = true)
        text(fan.name, x, top - 40f, 58f, width = 290f, centre = true)
        val middle = top - 130f - radius
        face(fan, fan.photo?.let(avatars::get), x, middle, radius, medals[i])
        if (i == 0) {
            // A crown
            val base = middle - radius - 30f
            val crown = Path()
            crown.moveTo(x - 90f, base)
            listOf(-105f to -110f, -45f to -50f, 0f to -140f, 45f to -50f, 105f to -110f, 90f to 0f).forEach { (dx, dy) -> crown.lineTo(x + dx, base + dy) }
            crown.close()
            canvas.drawPath(crown, fill(medals[0]))
        }
    }
}

internal fun Draw.shoes(r: YearReview) {
    val shoes = r.extras.shoes ?: return
    title("Tes chaussures")
    val pairs = shoes.pairs.take(4)
    val most = pairs.first().yearKm.coerceAtLeast(1.0)
    pairs.forEachIndexed { i, pair ->
        val y = 440f + i * 225f
        paragraph(pair.name, MARGIN, y, 52f, width = FULL, lines = 1)
        val w = ((FULL - 260f) * pair.yearKm / most).toFloat().coerceAtLeast(20f)
        canvas.drawRoundRect(RectF(MARGIN, y + 28f, MARGIN + w, y + 92f), 32f, 32f, fill(if (i == 0) t.accent else alpha(t.ink, 90)))
        text("${whole(pair.yearKm)} km", MARGIN + w + 24f, y + 78f, 50f, width = FULL - w - 24f)
        val total = pair.totalKm?.let { " · ${whole(it)} km au total" } ?: ""
        text("${plural(pair.runs, "sortie")}$total", MARGIN, y + 140f, 36f, alpha(t.ink, 190), regular)
    }
    val records = shoes.records.take(4)
    if (records.isEmpty()) return
    val top = 480f + pairs.size * 225f
    text("Sur tes records", MARGIN, top, 60f, t.accent)
    records.forEachIndexed { i, record ->
        val y = top + 100f + i * 100f
        text("${record.label} en ${Fmt.clock(record.seconds)}", MARGIN, y, 46f, width = 420f)
        paragraph(record.shoe, MARGIN + 450f, y, 44f, width = FULL - 450f, lines = 1)
    }
}

internal fun Draw.lifetime(r: YearReview) {
    val life = r.extras.lifetime ?: return
    title("Et depuis le début")
    text("depuis ${monthNames[life.since.monthValue - 1]} ${life.since.year}", MARGIN, 450f, 56f, t.accent, bold)
    text(whole(life.distance / 1000), WIDTH / 2f, 900f, 330f, centre = true)
    text("kilomètres", WIDTH / 2f, 1020f, 90f, t.accent, centre = true)
    table(listOfNotNull((hours(life.duration) to "heures").takeIf { it.first != "0" }, whole(life.count.toDouble()) to "activités"), 1280f, 190f)
}
