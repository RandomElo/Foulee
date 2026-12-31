package fr.foulee.app.domain

import fr.foulee.app.data.ActivityRow
import java.text.Normalizer

/** A personal record Eloi wrote himself ("RP") in the title or description of a run. [name]: that run. */
class Record(val label: String, val metres: Double, val seconds: Double, val name: String, val activity: ActivityRow)

/**
 * Reads the "RP" of the titles and descriptions. No time is ever made up: it is the one written next to the RP, else the time of the run,
 * and only when the run is that distance. A line that speaks of a record missed or aimed at is left aside.
 */
object PersonalRecords {
    private const val MIN_SPEED = 2.0
    private const val MAX_SPEED = 7.5

    /** How far from the distance a run may be for its own time to count. */
    private const val TOLERANCE = 0.05

    private val distances = listOf(
        Triple("Marathon", 42_195.0, Regex("(?<!semi[ -])\\bmarathon\\b")),
        Triple("Semi", 21_097.5, Regex("\\bsemi(?:[ -]?marathon)?\\b|\\b21(?:[.,]1)? ?km?\\b")),
        Triple("10 km", 10_000.0, Regex("\\b10 ?(?:km|k|bornes)\\b")),
        Triple("5 km", 5000.0, Regex("\\b5 ?(?:km|k)\\b|\\b5000(?: ?m)?\\b")),
        Triple("3000 m", 3000.0, Regex("\\b3 ?(?:km|k)\\b|\\b3000(?: ?m)?\\b")),
        Triple("1500 m", 1500.0, Regex("\\b1[.,]5 ?(?:km|k)\\b|\\b1500(?: ?m)?\\b")),
        Triple("1 km", 1000.0, Regex("\\b1 ?(?:km|k)\\b|\\b1000(?: ?m)?\\b|\\bkilometre\\b"))
    )

    private val marker = Regex("\\brp\\b|\\brecords? perso(?:nnels?)?\\b")
    private val denied = Regex("\\b(pas|rate|loupe|manque|objectif|viser|vise|presque|proche|loin|bientot|futur|prochain)\\b[^,.;!]{0,25}$")

    /** "1:23:48", "1h23'48", "1 h 23 min 48", "37:02", "37'02", "16 min 48"; a pace ("3'20 / km") is not a time. */
    private val time = Regex("(?<![\\d:'])(?:(\\d) ?(?:h|:) ?)?(\\d{1,2}) ?(?:min|mn|'|’|:) ?(\\d{2})(?!\\d)(?:\"|''| ?s\\b)?(?! ?/ ?km)")

    private fun plain(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace('\u00a0', ' ').replace('\u202f', ' ')

    private fun seconds(m: MatchResult): Double = (m.groupValues[1].toIntOrNull() ?: 0) * 3600.0 + m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()

    /** The match of [regex] closest to position [at]. */
    private fun nearest(regex: Regex, text: String, at: Int): MatchResult? = regex.findAll(text).minByOrNull { Math.abs(it.range.first - at) }

    private fun distanceIn(text: String, at: Int): Pair<String, Double>? = distances.mapNotNull { (label, metres, regex) -> nearest(regex, text, at)?.let { Triple(label, metres, Math.abs(it.range.first - at)) } }
        .minByOrNull { it.third }?.let { it.first to it.second }

    private fun matching(metres: Double?): Pair<String, Double>? = metres?.let { d -> distances.firstOrNull { Math.abs(d - it.second) <= it.second * TOLERANCE }?.let { it.first to it.second } }

    /** Every record written on [a], under the name [title]; [texts]: title and description, one entry per line. */
    private fun of(a: ActivityRow, title: String, texts: List<String>): List<Record> = texts.flatMap { line ->
        marker.findAll(line).mapNotNull { rp ->
            if (denied.containsMatchIn(line.substring(0, rp.range.first))) return@mapNotNull null
            val (label, metres) = distanceIn(line, rp.range.first) ?: distanceIn(plain(title), 0) ?: matching(a.distance) ?: return@mapNotNull null
            val written = time.findAll(line).filter { metres / seconds(it) in MIN_SPEED..MAX_SPEED }.minByOrNull { Math.abs(it.range.first - rp.range.first) }
            val total = written?.let(::seconds) ?: a.duration?.takeIf { matching(a.distance)?.second == metres } ?: return@mapNotNull null
            Record(label, metres, total, title, a)
        }.toList()
    }

    /** The record of each distance written in [runs]: the fastest one, the latest on a tie; shortest distance first. */
    fun find(runs: List<ActivityRow>): List<Record> = runs.filter { it.isRun }.flatMap { a ->
        val title = a.strava?.name?.takeIf { it.isNotBlank() } ?: a.name
        of(a, title, (listOf(a.name, a.strava?.name.orEmpty()) + a.strava?.description.orEmpty().lines()).map(::plain).distinct())
    }.groupBy { it.label }.values.map { same -> same.sortedByDescending { it.activity.startLocal }.minBy { it.seconds } }.sortedBy { it.metres }
}
