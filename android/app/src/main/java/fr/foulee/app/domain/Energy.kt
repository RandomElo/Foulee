package fr.foulee.app.domain

import fr.foulee.app.data.ActivityRow

/** kcal of an outing: the figure of the watch when it has one, otherwise an estimate from the body weight. */
object Energy {
    const val DEFAULT_WEIGHT_KG = 70.0

    /** Running costs about 1 kcal per kilo and per kilometre, whatever the pace. */
    private const val RUN_KCAL_PER_KG_KM = 1.0
    private const val RUN_MET = 9.8

    /** Metabolic equivalent (kcal per kilo and per hour) of the sports whose distance says nothing. */
    private fun met(a: ActivityRow) = when {
        a.category == "strength" -> 5.0
        a.type.contains("cycl") || a.type.contains("biking") -> 7.5
        a.type.contains("walking") -> 3.5
        a.type.contains("hiking") -> 6.0
        a.type.contains("swim") -> 7.0
        else -> 5.0
    }

    fun recorded(a: ActivityRow): Double? = a.calories?.takeIf { it > 0 }

    /** Null when there is neither a distance (run) nor a duration to start from. */
    fun estimate(a: ActivityRow, weightKg: Double): Double? {
        val hours = (a.duration ?: 0.0) / 3600
        val km = (a.distance ?: 0.0) / 1000
        return when {
            a.isRun && km > 0 -> RUN_KCAL_PER_KG_KM * weightKg * km
            hours > 0 -> (if (a.isRun) RUN_MET else met(a)) * weightKg * hours
            else -> null
        }
    }

    /**
     * Drops the Strava-only outings (negative id) recorded at the same time as a watch one: the same session that the matching could not pair,
     * which would count twice. Two real sessions cannot overlap.
     */
    fun withoutDuplicates(activities: List<ActivityRow>): List<ActivityRow> {
        fun span(a: ActivityRow) = YearReview.secondsOf(a.startLocal)?.let { it to it + (a.duration ?: 0.0) }
        val watch = activities.filter { it.id > 0 }.mapNotNull(::span).groupBy { it.first / 86_400 }
        return activities.filter { a ->
            if (a.id > 0) return@filter true
            // A hidden start time ("00:00") says nothing about the hour
            if (YearReview.minuteOfDay(a.startLocal) == null) return@filter true
            val (start, end) = span(a) ?: return@filter true
            watch[start / 86_400].orEmpty().none { (from, to) -> minOf(end, to) - maxOf(start, from) > 0.5 * minOf(end - start, to - from) }
        }
    }
}
