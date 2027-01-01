package fr.foulee.app.domain

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Sample
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

class SportTotal(val label: String, val days: Int, val count: Int, val distance: Double, val duration: Double)

class Persona(val name: String, val line: String)

/** Everything the year in review tells, computed from the local activities only. */
class YearReview(
    val year: Int,
    val count: Int,
    val distance: Double, // m
    val duration: Double, // s
    val elevation: Double, // m
    val activeDays: Int,
    val sports: List<SportTotal>,
    /** Seconds of sport per day */
    val perDay: Map<LocalDate, Double>,
    val monthDistance: List<Double>, // 12, m, running only
    val monthDuration: List<Double>, // 12, s, running only
    val bestMonth: Int, // 0..11, by running distance
    val longestStreakWeeks: Int,
    val favouriteDay: DayOfWeek?,
    val dayCounts: List<Int>, // Monday first
    /** Null when no start time is known */
    val favouriteMoment: String?,
    val momentCounts: List<Pair<String, Int>>,
    val longest: ActivityRow?,
    val highest: ActivityRow?,
    /** Best average speed of a run of 5 km or more */
    val fastest: ActivityRow?,
    val biggestWeek: Pair<LocalDate, Double>?, // monday, m of running
    val intervals: Int,
    val competitions: Int,
    val favouriteSession: Pair<String, Int>?,
    val persona: Persona,
    /** Same dates of the year before, null when the local history does not reach back far enough */
    val previousDistance: Double?,
    val previousDuration: Double?,
    val previousDays: Int?,
    val previousElevation: Double?,
    val extras: YearExtras
) {
    /** The rows of "face à l'année d'avant": only what is known, and not zero, on both sides. */
    val comparisons: List<Triple<String, Double, Double>>
        get() = listOfNotNull(
            previousDistance?.let { Triple("Distance (km)", distance / 1000, it / 1000) },
            previousDuration?.let { Triple("Temps (h)", duration / 3600, it / 3600) },
            previousDays?.let { Triple("Jours actifs", activeDays.toDouble(), it.toDouble()) },
            previousElevation?.let { Triple("Dénivelé (m)", elevation, it) }
        ).filter { Math.round(it.second) > 0 && Math.round(it.third) > 0 }

    companion object {
        /** A year is worth a story from this many activities on. */
        const val MIN_ACTIVITIES = 3

        fun dateOf(a: ActivityRow): LocalDate = LocalDate.parse(a.startLocal.take(10))

        /** Local start as seconds, to compare two outings. */
        fun secondsOf(startLocal: String): Long? = runCatching { java.time.LocalDateTime.parse(startLocal.take(19).replace(' ', 'T')).toEpochSecond(java.time.ZoneOffset.UTC) }.getOrNull()

        private const val EARTH_KM = 40075.0

        /** Straight line from Paris, from the nearest to the farthest. */
        private val FROM_PARIS = listOf(
            "Londres" to 344, "Madrid" to 1054, "Rome" to 1106, "Stockholm" to 1545, "Athènes" to 2097, "Moscou" to 2487,
            "Le Caire" to 3210, "Dubaï" to 5245, "New York" to 5840, "Tokyo" to 9720, "Sydney" to 16960
        )

        /** What a distance amounts to: a share of the way round the Earth, and the farthest city of the list it goes beyond. */
        fun distanceStory(meters: Double): List<String> {
            val km = meters / 1000
            val percent = (km * 100 / EARTH_KM).toInt()
            val earth = when {
                km >= EARTH_KM -> "${(km / EARTH_KM).toInt()} fois le tour de la Terre"
                percent > 0 -> "$percent\u00a0% du tour de la Terre"
                else -> null
            }
            val beyond = FROM_PARIS.lastOrNull { km > it.second }?.let { "plus loin que Paris → ${it.first}" }
            return listOfNotNull(earth, beyond)
        }

        fun years(activities: List<ActivityRow>): List<Int> = activities.groupingBy { dateOf(it).year }.eachCount().filter { it.value >= MIN_ACTIVITIES }.keys.sortedDescending()

        /** In January the story is the one of the year that just ended; without enough of it, the latest before, else the latest there is. */
        fun defaultYear(years: List<Int>, today: LocalDate): Int {
            val wanted = if (today.monthValue == 1) today.year - 1 else today.year
            return years.firstOrNull { it <= wanted } ?: years.firstOrNull() ?: wanted
        }

        /** Minutes since midnight of a start, null when the time is missing or hidden: an athlete who masks it gets "00:00". */
        fun minuteOfDay(startLocal: String): Int? {
            val hour = startLocal.drop(11).take(2).toIntOrNull() ?: return null
            return (hour * 60 + (startLocal.drop(14).take(2).toIntOrNull() ?: 0)).takeIf { it > 0 }
        }

        private fun mondayOf(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        private fun sportOf(a: ActivityRow) = when {
            a.isRun -> "Course à pied"
            a.type.contains("cycl") || a.type.contains("biking") -> "Vélo"
            a.type.contains("walking") -> "Marche"
            a.type.contains("hiking") -> "Randonnée"
            a.type.contains("swim") -> "Natation"
            a.category == "strength" -> "Musculation"
            else -> "Autres sports"
        }

        private fun momentOf(hour: Int) = when (hour) {
            in 5..10 -> "Matin"
            in 11..13 -> "Midi"
            in 14..17 -> "Après-midi"
            in 18..22 -> "Soir"
            else -> "Nuit"
        }

        /** Longest run of consecutive weeks with a session among those ending in [year], weeks of the year before included. */
        private fun streak(all: List<LocalDate>, year: Int): Int {
            var best = 0
            var current = 0
            var previous: LocalDate? = null
            for (monday in all.map { mondayOf(it) }.distinct().sorted()) {
                current = if (previous != null && previous.plusWeeks(1) == monday) current + 1 else 1
                previous = monday
                if (monday.plusDays(6).year == year || monday.year == year) best = maxOf(best, current)
            }
            return best
        }

        /** [curves]: the stored curves of an activity, read one at a time (best efforts). */
        fun of(activities: List<ActivityRow>, year: Int, today: LocalDate = LocalDate.now(), weightKg: Double = Energy.DEFAULT_WEIGHT_KG, curves: (Long) -> List<Sample>? = { null }): YearReview? {
            val dated = Energy.withoutDuplicates(activities).map { it to dateOf(it) }.filter { it.second <= today }
            val inYear = dated.filter { it.second.year == year }
            if (inYear.size < MIN_ACTIVITIES) return null
            val list = inYear.map { it.first }
            val runs = inYear.filter { it.first.isRun }

            val sports = inYear.groupBy { sportOf(it.first) }.map { (label, items) ->
                SportTotal(label, items.map { it.second }.distinct().size, items.size, items.sumOf { it.first.distance ?: 0.0 }, items.sumOf { it.first.duration ?: 0.0 })
            }.sortedWith(compareByDescending<SportTotal> { it.days }.thenByDescending { it.duration })

            // The biggest month is a matter of running: a month full of strength sessions does not count for it
            val months = runs.groupBy { it.second.monthValue - 1 }
            val monthDistance = (0..11).map { m -> months[m]?.sumOf { it.first.distance ?: 0.0 } ?: 0.0 }
            val monthDuration = (0..11).map { m -> months[m]?.sumOf { it.first.duration ?: 0.0 } ?: 0.0 }

            val dayCounts = DayOfWeek.entries.map { d -> inYear.count { it.second.dayOfWeek == d } }
            val moments = list.mapNotNull { minuteOfDay(it.startLocal)?.let { m -> momentOf(m / 60) } }.groupingBy { it }.eachCount()
            val momentCounts = listOf("Matin", "Midi", "Après-midi", "Soir", "Nuit").map { it to (moments[it] ?: 0) }.filter { it.second > 0 }

            val sessions = list.mapNotNull { it.intervalTitle }
            val favouriteSession = sessions.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.toPair()
            val weeks = runs.groupBy { mondayOf(it.second) }.mapValues { w -> w.value.sumOf { it.first.distance ?: 0.0 } }

            // Year in progress: the year before is cut at the same date, so that the two compare
            val end = if (year == today.year) today.minusYears(1) else LocalDate.of(year - 1, 12, 31)
            val complete = dated.any { it.second <= LocalDate.of(year - 1, 1, 31) }
            val before = if (complete) dated.filter { it.second.year == year - 1 && it.second <= end } else emptyList()

            val activeDays = inYear.map { it.second }.distinct().size
            val distance = list.sumOf { it.distance ?: 0.0 }
            val elevation = list.sumOf { it.elevation ?: 0.0 }
            val streak = streak(dated.map { it.second }, year)
            val intervals = list.count { it.category == "interval" }
            return YearReview(
                year = year,
                count = list.size,
                distance = distance,
                duration = list.sumOf { it.duration ?: 0.0 },
                elevation = elevation,
                activeDays = activeDays,
                sports = sports,
                perDay = inYear.groupBy { it.second }.mapValues { d -> d.value.sumOf { it.first.duration ?: 0.0 } },
                monthDistance = monthDistance,
                monthDuration = monthDuration,
                bestMonth = monthDistance.indices.maxBy { monthDistance[it] },
                longestStreakWeeks = streak,
                favouriteDay = DayOfWeek.entries.maxBy { dayCounts[it.value - 1] },
                dayCounts = dayCounts,
                favouriteMoment = momentCounts.maxByOrNull { it.second }?.first,
                momentCounts = momentCounts,
                longest = runs.map { it.first }.filter { (it.distance ?: 0.0) > 0 }.maxByOrNull { it.distance ?: 0.0 },
                highest = list.filter { (it.elevation ?: 0.0) > 0 }.maxByOrNull { it.elevation ?: 0.0 },
                // Treadmill and too short runs would not be a fair best
                fastest = runs.map { it.first }.filter { (it.distance ?: 0.0) >= 4900 && !it.type.contains("treadmill") }.maxByOrNull { it.averageSpeed ?: 0.0 }?.takeIf { (it.averageSpeed ?: 0.0) > 0 },
                biggestWeek = weeks.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.toPair(),
                intervals = intervals,
                competitions = list.count { it.category == "competition" },
                favouriteSession = favouriteSession,
                persona = persona(list.size, runs.size, intervals, runs.sumOf { it.first.distance ?: 0.0 }, runs.sumOf { it.first.elevation ?: 0.0 }, streak, moments),
                previousDistance = before.sumOf { it.first.distance ?: 0.0 }.takeIf { it > 0 },
                previousDuration = before.sumOf { it.first.duration ?: 0.0 }.takeIf { it > 0 },
                previousDays = before.takeIf { it.isNotEmpty() }?.map { it.second }?.distinct()?.size,
                previousElevation = before.sumOf { it.first.elevation ?: 0.0 }.takeIf { it > 0 },
                extras = YearExtras.of(dated.filter { it.second.year <= year }.map { it.first }, year, curves, weightKg)
            )
        }

        /** The first trait that stands out, in this order. */
        private fun persona(count: Int, runs: Int, intervals: Int, distance: Double, elevation: Double, streak: Int, moments: Map<String, Int>): Persona = when {
            streak >= 20 -> Persona("Le métronome", "$streak semaines d'affilée sans rien lâcher.")
            runs > 0 && intervals >= runs * 0.25 -> Persona("Le pistard", "$intervals fractionnés : la piste te connaît.")
            distance > 0 && elevation / (distance / 1000) >= 15 -> Persona("Le grimpeur", "Quand ça monte, tu y vas.")
            (moments["Matin"] ?: 0) >= count * 0.5 -> Persona("Le lève-tôt", "Ta séance est faite avant que la journée commence.")
            (moments["Soir"] ?: 0) + (moments["Nuit"] ?: 0) >= count * 0.5 -> Persona("Le noctambule", "Ta journée finit toujours en mouvement.")
            runs > 0 && distance / runs >= 12_000 -> Persona("L'endurant", "Chez toi, ça part rarement pour peu.")
            else -> Persona("Le régulier", "Une séance après l'autre, et ça compte.")
        }
    }
}
