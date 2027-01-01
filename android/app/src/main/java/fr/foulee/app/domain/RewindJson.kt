package fr.foulee.app.domain

import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/*
 * The figures of the year as the animated template reads them (outils/rewind/gabarit.html, keys and types in contrat.json).
 * Nothing is computed again: these are the figures of [YearReview]. A value without data is left out, never written as zero.
 */
object RewindJson {
    private const val MAX_TRACES = 30
    private const val STRONG_DAY_S = 4500.0
    private val day = DateTimeFormatter.ofPattern("MM-dd")
    private val monthName = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRANCE)

    private fun round(v: Double) = v.roundToInt()
    private fun km(metres: Double) = round(metres / 1000)
    private fun hours(seconds: Double) = round(seconds / 3600)
    private fun list(vararg items: Any) = JSONArray(items.toList())
    private fun <T> array(items: List<T>, map: (T) -> Any) = JSONArray(items.map(map))

    /** "7h", "15h30". */
    private fun clockHour(minutes: Int) = "${minutes / 60}h" + if (minutes % 60 == 0) "" else "${minutes % 60}".padStart(2, '0')

    private fun shape(track: List<Pair<Double, Double>>) = TraceMasquee.shape(track)?.let { segments -> array(segments) { s -> array(s) { list(it.first, it.second) } } }

    private fun athletes(fans: List<Fan>) = array(fans) { list(it.name, it.count) }

    /**
     * [tracks]: GPS tracks of the runs of the year, [topTrack] the one of the most applauded outing; both are masked here.
     * [photos]: pictures as `data:` URIs by their address. [start]: slide to open on.
     */
    fun of(
        r: YearReview,
        firstName: String?,
        tracks: List<List<Pair<Double, Double>>>,
        topTrack: List<Pair<Double, Double>>? = null,
        photos: Map<String, String> = emptyMap(),
        start: Int = 0
    ): JSONObject {
        val x = r.extras
        val out = JSONObject()
        fun put(key: String, value: Any?) {
            if (value != null) out.put(key, value)
        }
        put("nom", firstName?.takeIf { it.isNotBlank() })
        put("an", r.year)
        put("depart", start)
        put("activites", r.count)
        put("km", km(r.distance))
        put("h", hours(r.duration))
        put("jours", r.activeDays)
        put("dplus", round(r.elevation))

        val before = JSONObject()
        r.previousDistance?.let { km(it) }?.takeIf { it > 0 }?.let { before.put("km", it) }
        r.previousDuration?.let { hours(it) }?.takeIf { it > 0 }?.let { before.put("h", it) }
        r.previousDays?.takeIf { it > 0 }?.let { before.put("jours", it) }
        r.previousElevation?.let { round(it) }?.takeIf { it > 0 }?.let { before.put("dplus", it) }
        put("avant", before.takeIf { it.length() > 0 })

        x.calories?.let {
            put("kcal", round(it.total))
            put("kcalSur", it.count)
            put("kcalEstimees", it.estimated)
        }
        put("mois", array(r.monthDistance) { km(it) })
        put("moisH", array(r.monthDuration) { hours(it) })
        put("meilleurMois", r.bestMonth)
        val days = r.perDay.keys.sorted()
        put("joursActifs", array(days) { it.format(day) })
        put("joursForts", array(days.filter { r.perDay.getValue(it) >= STRONG_DAY_S }) { it.format(day) })
        put(
            "sports",
            array(r.sports.take(5)) {
                val detail = if (it.distance >= 1000) "${km(it.distance)} km" else hours(it.duration).takeIf { h -> h > 0 }?.let { h -> "$h h" } ?: ""
                list(it.label, it.days, detail)
            }
        )
        put("sportsEnJours", true)
        put("serie", r.longestStreakWeeks)
        put("semaine", array(r.dayCounts) { it })
        x.slot?.let {
            put("creneau", "${clockHour(it.from)} – ${clockHour(it.to)}")
            put("creneauPct", it.share)
        }
        x.zones?.let { zones -> put("zones", array(zones) { round(it * 100 / zones.sum()) }) }

        put("fractio", r.intervals.takeIf { it > 0 })
        put("competitions", r.competitions.takeIf { it > 0 })
        put("seanceFetiche", r.favouriteSession?.let { list(it.first, it.second) })
        put("repetition", x.rep?.let { JSONObject().put("label", it.label).put("seances", it.sessions).put("reps", it.reps) })

        x.strength?.let { gym ->
            put("muscu", array(gym.months) { it })
            put("muscuH", if (gym.duration >= 3600) hours(gym.duration) else 0)
            put("muscuMin", round(gym.duration / gym.sessions / 60))
            put("muscuSemaines", gym.weeks)
            put("muscles", gym.muscles.takeIf { it.isNotEmpty() }?.let { m -> array(m) { list(it.first, it.second) } })
        }

        val records = JSONArray()
        r.longest?.let { records.put(list("Sortie la plus longue", Fmt.km(it.distance), Fmt.dayMonth(YearReview.dateOf(it)))) }
        r.fastest?.let { records.put(list("Meilleure allure (5 km et plus)", Fmt.pace(it.averageSpeed), "${Fmt.km(it.distance)} · ${Fmt.dayMonth(YearReview.dateOf(it))}")) }
        r.biggestWeek?.let { records.put(list("Plus grosse semaine", "${km(it.second)} km", Fmt.week(it.first))) }
        r.highest?.let { records.put(list("Le plus de dénivelé", "${round(it.elevation ?: 0.0)} m", Fmt.dayMonth(YearReview.dateOf(it)))) }
        put("records", records)
        put("temps", array(x.bests) { list(it.label, Fmt.clock(it.seconds), "${Fmt.dayMonth(it.date)} ${it.date.year} · ${it.name}", it.record) })

        x.kudos?.let { kudos ->
            put("kudos", kudos.total)
            put("kudosMoy", String.format(Locale.FRANCE, "%.1f", kudos.total.toDouble() / kudos.read))
            put("sorties", kudos.read)
            val top = kudos.top
            val distance = top.distance?.takeIf { it > 0 }?.let { " · ${Fmt.km(it)}" } ?: ""
            val best = JSONObject().put("kudos", kudos.topCount)
                .put("nom", top.strava?.name?.takeIf { it.isNotBlank() } ?: top.name)
                .put("detail", "${Fmt.dayMonth(YearReview.dateOf(top))}$distance")
            topTrack?.let { shape(it) }?.let { best.put("trace", it) }
            put("topSortie", best)
            put("fans", kudos.fans.takeIf { it.isNotEmpty() }?.let { athletes(it) })
        }
        put("partenaires", x.partners.takeIf { it.isNotEmpty() }?.let { athletes(it) })
        // Same order as the names; a missing picture is a null, drawn as initials
        fun pictures(fans: List<Fan>) = array(fans) { fan -> fan.photo?.let(photos::get) ?: JSONObject.NULL }
        val faces = JSONObject()
        x.kudos?.fans?.takeIf { it.isNotEmpty() }?.let { faces.put("fans", pictures(it)) }
        x.partners.takeIf { it.isNotEmpty() }?.let { faces.put("partenaires", pictures(it)) }
        put("photos", faces.takeIf { it.length() > 0 })

        val pairs = x.shoes?.pairs.orEmpty().take(4)
        put(
            "chaussures",
            array(pairs) {
                val total = it.totalKm?.let { t -> " · ${round(t)} km au total" } ?: ""
                list(it.name, round(it.yearKm), "${it.runs} sortie${if (it.runs > 1) "s" else ""}$total")
            }
        )
        put("chaussuresRecords", x.shoes?.records?.take(4)?.takeIf { it.isNotEmpty() }?.let { l -> array(l) { list("${it.label} en ${Fmt.clock(it.seconds)}", it.shoe) } })

        // One trace per core at once: a year holds hundreds
        val shapes = tracks.parallelStream().map { java.util.Optional.ofNullable(shape(it)) }.collect(java.util.stream.Collectors.toList()).mapNotNull { it.orElse(null) }
        // Spread over the whole year
        put("traces", array(if (shapes.size <= MAX_TRACES) shapes else (0 until MAX_TRACES).map { shapes[it * shapes.size / MAX_TRACES] }) { it })
        x.lifetime?.takeIf { km(it.distance) > 0 }?.let {
            put("total", JSONObject().put("km", km(it.distance)).put("h", hours(it.duration)).put("act", it.count).put("depuis", it.since.format(monthName)))
        }
        put("profil", list(r.persona.name, r.persona.line))
        return out
    }
}
