package fr.foulee.app.domain

import java.time.LocalDate
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.DailyRow

/** One line of the card: the value of the week beside the usual one. */
class RecoveryLine(val label: String, val value: String, val usual: String)

class RecoveryNight(val date: String, val day: String, val hrv: String, val restingHr: String, val sleep: String, val low: Boolean)

class RecoveryWeek(
    /** "normal", "watch", "degraded" or "short" */
    val state: String,
    val stateLabel: String,
    /** Mean of the notes of the nights, null without enough of them */
    val score: Double?,
    val from: String,
    val to: String,
    val period: String,
    val lines: List<RecoveryLine>,
    /** The low nights: "mer. 25 (VFC 47 ms)" */
    val low: List<String>,
    val nights: List<RecoveryNight>,
)

/**
 * "Récup · 7 nuits": the week of nights against the usual. Mirrored by desktop/core/src/recovery.ts.
 * Base: the 28 nights before the last 7. The usual value is the median of the base.
 */
object RecoveryWeeks {
    private const val WINDOW = 7
    private const val BASE = 28
    private const val MIN_BASE = 14
    private const val MIN_NIGHTS = 4
    private const val LOW_NIGHT = -1.0
    private const val MAD_TO_SD = 1.4826

    // Monday first. Written here so that the phone and the PC show the same dates
    private val DAYS = listOf("lun.", "mar.", "mer.", "jeu.", "ven.", "sam.", "dim.")
    private val MONTHS = listOf("janv", "févr", "mars", "avr", "mai", "juin", "juil", "août", "sept", "oct", "nov", "déc")

    private fun dayName(d: LocalDate) = "${DAYS[d.dayOfWeek.value - 1]} ${d.dayOfMonth}"
    private fun dayMonth(d: LocalDate) = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}"
    private fun period(from: LocalDate, to: LocalDate) =
        "Nuits du ${if (from.year == to.year && from.month == to.month) from.dayOfMonth.toString() else dayMonth(from)} au ${dayMonth(to)}"

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
    }

    private class Measure(
        val label: String,
        /** Short name, for the reason of a low night */
        val short: String,
        val of: (DailyRow) -> Double?,
        /** Smallest median absolute deviation: under it, it is only noise */
        val floor: Double,
        /** -1 when going up is bad (resting heart rate) */
        val sign: Int,
        val value: (Double) -> String,
        val usual: (Double) -> String,
    )

    private val MEASURES = listOf(
        Measure("VFC", "VFC", { it.hrvNight }, 3.0, 1, { "${Insights.dec(it)}${Txt.NBSP}ms" }, { Insights.dec(it) }),
        Measure("FC de repos", "FC repos", { it.restingHr }, 1.0, -1, { "${Insights.dec(it)}${Txt.NBSP}bpm" }, { Insights.dec(it) }),
        Measure("Sommeil", "sommeil", { it.sleepSeconds }, 20.0 * 60, 1, { Txt.hours(it) }, { Txt.hours(it) }),
    )

    private class Ref(val m: Measure, val usual: Double, val spread: Double)
    private class Z(val m: Measure, val x: Double, val z: Double)

    /** A night exists when the watch measured the HRV or the sleep: the resting heart rate alone also comes from the day. */
    private fun isNight(d: DailyRow) = d.hrvNight != null || d.sleepSeconds != null

    /** Km and days run over the 7 days ending on [end]. */
    private fun runWeek(runs: List<ActivityRow>, end: LocalDate): Pair<Double, Int> {
        val start = end.minusDays(WINDOW - 1L).toString()
        val last = end.toString()
        val inside = runs.filter { it.startLocal.take(10).let { d -> d >= start && d <= last } }
        return inside.sumOf { it.distance ?: 0.0 } / 1000 to inside.map { it.startLocal.take(10) }.toSet().size
    }

    /** Null without any night, or with fewer than 14 nights of base. */
    fun of(activities: List<ActivityRow>, daily: List<DailyRow>, today: LocalDate = LocalDate.now()): RecoveryWeek? {
        val nights = daily.filter { it.date <= today.toString() && isNight(it) }.associateBy { it.date }
        // The window stops at the last night received: the one of the day is not always synced
        val to = nights.keys.maxOrNull()?.let { LocalDate.parse(it) } ?: return null
        val from = to.minusDays(WINDOW - 1L)
        val baseDates = (0 until BASE).map { from.minusDays((BASE - it).toLong()).toString() }
        if (baseDates.count { it in nights } < MIN_BASE) return null
        // Each measure takes all its values of the base, even from a day without a night
        val byDate = daily.associateBy { it.date }
        val base = baseDates.mapNotNull { byDate[it] }
        val refs = MEASURES.mapNotNull { m ->
            val v = base.mapNotNull(m.of)
            if (v.size < MIN_BASE) return@mapNotNull null
            val usual = median(v)
            Ref(m, usual, MAD_TO_SD * maxOf(median(v.map { Math.abs(it - usual) }), m.floor))
        }
        if (refs.isEmpty()) return null

        val dates = (0 until WINDOW).map { from.plusDays(it.toLong()) }
        val notes = ArrayList<Double>()
        val low = ArrayList<String>()
        val rows = dates.map { date ->
            val d = nights[date.toString()]
            var isLow = false
            if (d != null) {
                val z = refs.mapNotNull { r -> r.m.of(d)?.let { x -> Z(r.m, x, r.m.sign * (x - r.usual) / r.spread) } }
                if (z.isNotEmpty()) {
                    val note = z.sumOf { it.z } / z.size
                    notes.add(note)
                    isLow = note <= LOW_NIGHT
                    if (isLow) {
                        val worst = z.minBy { it.z }
                        low.add("${dayName(date)} (${worst.m.short} ${worst.m.value(worst.x)})")
                    }
                }
            }
            fun show(m: Measure) = d?.let { m.of(it) }?.let { m.value(it) } ?: "–"
            RecoveryNight(date.toString(), dayName(date), show(MEASURES[0]), show(MEASURES[1]), show(MEASURES[2]), isLow)
        }

        val score = if (notes.size >= MIN_NIGHTS) notes.sum() / notes.size else null
        val state = when {
            score == null -> "short"
            score <= -0.5 || low.size >= 3 -> "degraded"
            score <= -0.25 || low.size >= 2 -> "watch"
            else -> "normal"
        }
        val label = when (state) {
            "short" -> "pas assez de nuits"
            "degraded" -> "dégradée"
            "watch" -> "à surveiller"
            else -> "normale"
        }

        val week = dates.mapNotNull { nights[it.toString()] }
        val lines = MEASURES.map { m ->
            val v = week.mapNotNull(m.of)
            val ref = refs.find { it.m === m }
            RecoveryLine(m.label, if (v.isNotEmpty()) m.value(v.sum() / v.size) else "–", ref?.let { m.usual(it.usual) } ?: "–")
        }.toMutableList()
        val runs = activities.filter { it.isRun }
        val first = runs.minOfOrNull { it.startLocal.take(10) }
        // The 4 weeks of the base, without those before the first known run
        val before = listOf(3, 2, 1, 0).map { from.minusDays(1L + WINDOW * it) }
            .filter { first != null && first <= it.minusDays(WINDOW - 1L).toString() }
            .map { runWeek(runs, it) }
        val now = runWeek(runs, to)
        lines.add(RecoveryLine("Course", "${Insights.dec(now.first)}${Txt.NBSP}km", if (before.isNotEmpty()) "${Insights.dec(median(before.map { it.first }))}${Txt.NBSP}km" else "–"))
        lines.add(RecoveryLine("Jours courus", now.second.toString(), if (before.isNotEmpty()) Insights.dec(median(before.map { it.second.toDouble() })) else "–"))

        return RecoveryWeek(state, label, score, from.toString(), to.toString(), period(from, to), lines, low, rows)
    }
}
