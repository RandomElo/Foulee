package fr.foulee.app.domain

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Sample
import fr.foulee.app.sync.Kudoer
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

class Fan(val name: String, val count: Int, val photo: String? = null)

/** Sessions in the gym: count, seconds, weeks with at least one, sessions per month, and the muscles the titles name. */
class StrengthYear(val sessions: Int, val duration: Double, val weeks: Int, val months: List<Int>, val muscles: List<Pair<String, Int>>)

/** Kudos of the outings whose list the server has read ([read] of them). [fans]: the three most faithful, empty with a single giver. */
class KudosYear(val total: Int, val read: Int, val top: ActivityRow, val topCount: Int, val fans: List<Fan>)

/** The interval effort run in the most sessions: "200 m", "3 min". */
class FavouriteRep(val label: String, val sessions: Int, val reps: Int)

/** [record]: written "RP" by Eloi on the run [name]; otherwise the fastest stretch of the curves of the year. */
class BestEffort(val label: String, val seconds: Double, val date: LocalDate, val name: String, val record: Boolean = false)

/** A pair worn this year: [yearKm] run in it, [totalKm] as Strava counts them since new. */
class ShoeUse(val name: String, val yearKm: Double, val totalKm: Double?, val runs: Int)

/** The pair worn for a record written "RP". */
class ShoeRecord(val label: String, val seconds: Double, val shoe: String)

class Shoes(val pairs: List<ShoeUse>, val records: List<ShoeRecord>)

/** The part of the day, in minutes since midnight, that gathers a telling [share] (%) of the starts. */
class TimeSlot(val from: Int, val to: Int, val share: Int)

/** Everything since the first activity, up to the end of the year told. */
class Lifetime(val since: LocalDate, val count: Int, val distance: Double, val duration: Double)

/** kcal of [count] activities, [estimated] of which had no figure of their own (see [Energy]). */
class Calories(val total: Double, val count: Int, val estimated: Int)

/** The slides beyond the totals. Each value is null or empty without real data: its slide is then left out. */
class YearExtras(
    val kudos: KudosYear?,
    val rep: FavouriteRep?,
    val bests: List<BestEffort>,
    /** Seconds in heart-rate zones 1 to 5 */
    val zones: List<Double>?,
    val lifetime: Lifetime?,
    val calories: Calories?,
    val strength: StrengthYear?,
    val slot: TimeSlot?,
    /** The three athletes met the most often, with the number of outings together */
    val partners: List<Fan>,
    val shoes: Shoes?
) {
    companion object {
        private const val MIN_ZONE_SECONDS = 3600.0
        private const val MIN_REP_SESSIONS = 2

        /** Faster than this over a whole effort is a GPS jump, not running. */
        private const val MAX_SPEED = 7.5
        private val DISTANCES = listOf("1 km" to 1000.0, "5 km" to 5000.0, "10 km" to 10_000.0, "Semi" to 21_097.5)

        /** [history]: every activity up to the end of [year]. */
        fun of(history: List<ActivityRow>, year: Int, curves: (Long) -> List<Sample>?, weightKg: Double = Energy.DEFAULT_WEIGHT_KG): YearExtras {
            val list = history.filter { YearReview.dateOf(it).year == year }
            val zones = (0..4).map { z -> list.sumOf { it.hrZones?.getOrNull(z) ?: 0.0 } }
            val since = history.minOfOrNull { YearReview.dateOf(it) }
            return YearExtras(
                kudos = kudos(list),
                rep = rep(list.mapNotNull { it.intervalTitle }),
                bests = bests(list, history, curves),
                zones = zones.takeIf { it.sum() >= MIN_ZONE_SECONDS },
                lifetime = since?.takeIf { it.year < year }?.let {
                    Lifetime(it, history.size, history.sumOf { a -> a.distance ?: 0.0 }, history.sumOf { a -> a.duration ?: 0.0 })
                },
                calories = calories(list, weightKg),
                strength = strength(list.filter { it.category == "strength" }),
                slot = slot(list.mapNotNull { YearReview.minuteOfDay(it.startLocal) }),
                partners = podium(list.flatMap { a -> a.strava?.partners.orEmpty().distinctBy { it.id.ifEmpty { it.name } } }),
                shoes = shoes(list, history)
            )
        }

        private fun calories(list: List<ActivityRow>, weightKg: Double): Calories? {
            var total = 0.0
            var count = 0
            var estimated = 0
            for (a in list) {
                val recorded = Energy.recorded(a)
                val kcal = recorded ?: Energy.estimate(a, weightKg) ?: continue
                total += kcal
                count++
                if (recorded == null) estimated++
            }
            return if (count > 0) Calories(total, count, estimated) else null
        }

        /** Words Eloi writes in the titles and descriptions of his sessions, without accents. */
        private val muscles = listOf(
            "Pectoraux" to "pecs?|pectoraux|developpe couche|pompes?",
            "Dos" to "dos|tractions?|rowing|tirages?",
            "Épaules" to "epaules?|developpe militaire|elevations?",
            "Biceps" to "biceps",
            "Triceps" to "triceps",
            "Jambes" to "jambes?|squats?|presse|fentes?|leg|mollets?|cuisses?",
            "Abdos" to "abdos?|abdominaux|gainage|crunchs?|planche",
            "Fessiers" to "fessiers?|hip thrusts?"
        ).map { (label, words) -> label to Regex("\\b($words)\\b") }

        private fun plain(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

        private fun strength(list: List<ActivityRow>): StrengthYear? {
            if (list.isEmpty()) return null
            val dates = list.map { YearReview.dateOf(it) }
            val texts = list.map { plain("${it.name} ${it.strava?.name.orEmpty()} ${it.strava?.description.orEmpty()}") }
            return StrengthYear(
                sessions = list.size,
                duration = list.sumOf { it.duration ?: 0.0 },
                weeks = dates.map { it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }.distinct().size,
                months = (1..12).map { m -> dates.count { it.monthValue == m } },
                // A muscle named once says nothing about a habit
                muscles = muscles.map { (label, words) -> label to texts.count { words.containsMatchIn(it) } }.filter { it.second >= 2 }.sortedByDescending { it.second }.take(5)
            )
        }

        private const val SLOT_SHARE = 40
        private const val SLOT_STEP = 30
        private val SLOT_WIDTHS = 60..240 step SLOT_STEP

        /** The narrowest window (1 to 4 h, on the half hour) holding 40 % of the starts, else the best one of 4 h. */
        fun slot(starts: List<Int>): TimeSlot? {
            if (starts.isEmpty()) return null
            var best: TimeSlot? = null
            for (width in SLOT_WIDTHS) {
                // Among equal windows, the one whose starts sit best in its middle
                val from = (0..24 * 60 - width step SLOT_STEP).maxWith(
                    compareBy<Int> { from -> starts.count { it in from until from + width } }
                        .thenByDescending { from -> Math.abs(starts.filter { it in from until from + width }.ifEmpty { listOf(0) }.average() - (from + width / 2)) }
                )
                best = TimeSlot(from, from + width, starts.count { it in from until from + width } * 100 / starts.size)
                if (best.share >= SLOT_SHARE) break
            }
            return best
        }

        private fun kudos(list: List<ActivityRow>): KudosYear? {
            val read = list.mapNotNull { a -> a.strava?.kudoers?.let { a to it } }
            val total = read.sumOf { it.second.size }
            if (total == 0) return null
            val top = read.maxBy { it.second.size }
            val givers = read.flatMap { it.second }.groupBy { it.id.ifEmpty { it.name } }
            val fans = if (givers.size < 2) emptyList() else podium(read.flatMap { it.second })
            return KudosYear(total, read.size, top.first, top.second.size, fans)
        }

        /** The three athletes who come back the most in [meetings]. */
        private fun podium(meetings: List<Kudoer>): List<Fan> = meetings.groupBy { it.id.ifEmpty { it.name } }.values
            .map { g -> Fan(g.first().name, g.size, g.firstNotNullOfOrNull { it.photo }) }
            .sortedWith(compareByDescending<Fan> { it.count }.thenBy { it.name }).take(3)

        private fun shoeOf(a: ActivityRow) = a.strava?.shoe?.takeIf { it.id.isNotEmpty() }

        private fun shoes(list: List<ActivityRow>, history: List<ActivityRow>): Shoes? {
            val worn = list.filter { it.isRun && shoeOf(it) != null }.groupBy { shoeOf(it)!!.id }
            if (worn.isEmpty()) return null
            val pairs = worn.values.map { runs ->
                // The latest run carries the latest name and total
                val latest = shoeOf(runs.maxBy { it.startLocal })!!
                ShoeUse(latest.name, runs.sumOf { it.distance ?: 0.0 } / 1000, latest.km?.takeIf { it >= 1 }, runs.size)
            }.filter { it.yearKm >= 1 }.sortedByDescending { it.yearKm }
            if (pairs.isEmpty()) return null
            val records = PersonalRecords.find(history).mapNotNull { r -> shoeOf(r.activity)?.let { ShoeRecord(r.label, r.seconds, it.name) } }
            return Shoes(pairs, records)
        }

        private val recovery = Regex("\\(r[^)]*\\)")
        private val block = Regex("^(\\d+) × \\((.*)\\)$")
        private val repeated = Regex("^(?:(\\d+) × )?(\\d+(?:,\\d+)? ?(?:km|min(?: \\d{2})?|m|s))(?: .*)?$")

        /** "a + (b + c)" cut at the "+" outside the brackets. */
        private fun parts(title: String): List<String> {
            val out = ArrayList<String>()
            var depth = 0
            var from = 0
            title.forEachIndexed { i, ch ->
                if (ch == '(') depth++
                if (ch == ')') depth--
                if (ch == '+' && depth == 0) {
                    out.add(title.substring(from, i).trim())
                    from = i + 1
                }
            }
            out.add(title.substring(from).trim())
            return out
        }

        /** Efforts of one title, as (label, how many): "2 × (6 × 200 m) + 1000 m" gives 200 m twelve times and 1000 m once. */
        fun efforts(title: String): List<Pair<String, Int>> {
            val clean = recovery.replace(title.replace('\u00a0', ' ').replace('\u202f', ' '), "").replace(Regex(" {2,}"), " ").replace(" )", ")").trim()
            fun read(part: String, times: Int): List<Pair<String, Int>> {
                block.find(part)?.let { m -> return parts(m.groupValues[2]).flatMap { read(it, times * m.groupValues[1].toInt()) } }
                val m = repeated.find(part) ?: return emptyList()
                return listOf(m.groupValues[2] to times * (m.groupValues[1].toIntOrNull() ?: 1))
            }
            return parts(clean).flatMap { read(it, 1) }
        }

        private fun rep(titles: List<String>): FavouriteRep? {
            val sessions = titles.map { t -> efforts(t).groupBy({ it.first }, { it.second }).mapValues { it.value.sum() } }
            val all = sessions.flatMap { it.keys }.distinct().map { label -> FavouriteRep(label, sessions.count { label in it }, sessions.sumOf { it[label] ?: 0 }) }
            return all.filter { it.sessions >= MIN_REP_SESSIONS }.maxWithOrNull(compareBy<FavouriteRep> { it.sessions }.thenBy { it.reps })
        }

        /** Fastest time over [distance] metres inside one curve, null when the run is shorter. */
        fun fastest(samples: List<Sample>, distance: Double): Double? {
            val points = samples.mapNotNull { s -> if (s.d != null && s.t != null) s.d to s.t else null }
            var best: Double? = null
            var end = 0
            for ((d, t) in points) {
                while (end < points.size && points[end].first - d < distance) end++
                if (end >= points.size) break
                val (d1, t1) = points[end]
                val (d0, t0) = points[end - 1]
                val at = if (d1 > d0) t0 + (t1 - t0) * (d + distance - d0) / (d1 - d0) else t1
                val time = at - t
                if (time > 0 && distance / time <= MAX_SPEED && (best == null || time < best)) best = time
            }
            return best
        }

        /** The records Eloi wrote come first; the curves of the year fill the distances he did not mark. */
        private fun bests(list: List<ActivityRow>, history: List<ActivityRow>, curves: (Long) -> List<Sample>?): List<BestEffort> {
            val records = PersonalRecords.find(history).map { BestEffort(it.label, it.seconds, YearReview.dateOf(it.activity), it.name, record = true) }
            val marked = records.map { it.label }.toSet()
            val found = arrayOfNulls<BestEffort>(DISTANCES.size)
            for (a in list) {
                // A treadmill measures its own distance: not a fair best
                if (!a.isRun || a.type.contains("treadmill") || (a.distance ?: 0.0) < DISTANCES.first().second) continue
                val samples = curves(a.id) ?: continue
                DISTANCES.forEachIndexed { i, (label, metres) ->
                    if (label in marked) return@forEachIndexed
                    val time = fastest(samples, metres) ?: return@forEachIndexed
                    if (time < (found[i]?.seconds ?: Double.MAX_VALUE)) found[i] = BestEffort(label, time, YearReview.dateOf(a), a.strava?.name?.takeIf { it.isNotBlank() } ?: a.name)
                }
            }
            val order = listOf("1 km", "1500 m", "3000 m", "5 km", "10 km", "Semi", "Marathon")
            return (records + found.filterNotNull()).sortedBy { order.indexOf(it.label) }
        }
    }
}
