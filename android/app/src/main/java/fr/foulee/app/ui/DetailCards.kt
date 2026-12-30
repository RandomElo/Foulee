package fr.foulee.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.foulee.app.data.ActivityDetail
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.IntervalAnalysis
import fr.foulee.app.domain.LapInfo
import fr.foulee.app.domain.LapRole
import fr.foulee.app.domain.Split
import fr.foulee.app.sync.StravaActivity
import fr.foulee.app.sync.StravaSync
import kotlin.math.abs
import kotlin.math.roundToInt

/** Moving average over [window] points, ignoring gaps. */
private fun smooth(values: List<Double?>, window: Int): List<Double?> = values.indices.map { i ->
    val part = values.subList(maxOf(0, i - window / 2), minOf(values.size, i + window / 2 + 1)).filterNotNull()
    if (values[i] == null || part.isEmpty()) null else part.average()
}

@Composable
internal fun Curves(detail: ActivityDetail, a: ActivityRow, showAltitude: Boolean) {
    val pal = LocalPal.current
    val samples = detail.samples
    // One touched point shared by the three curves: the pace, the heart rate and the altitude of the same moment
    var sel by remember(detail) { mutableStateOf<Int?>(null) }
    if (detail.track.size >= 2) Card(title = "Parcours") { RouteMap(detail.track) }
    if (samples.size < 10) return
    val last = samples.lastOrNull { it.d != null }?.d ?: 0.0
    val labels = listOf(0, samples.size / 2, samples.size - 1).map { i -> i to "${Fmt.num((samples[i].d ?: 0.0) / 1000, if (last >= 20_000) 0 else 1)} km" }

    if (a.isRun) {
        // Standing still or walking (recoveries) counts as the slowest pace instead of leaving a hole in the curve
        val pace = smooth(samples.map { it.speed?.coerceAtLeast(0.5) }, 5).map { s -> s?.let { 1000 / it }?.coerceAtMost(600.0) }
        fun pointText(i: Int): String = listOfNotNull(
            samples[i].d?.let { "${Fmt.num(it / 1000, 2)} km" },
            pace.getOrNull(i)?.let { "${Fmt.clock(it)} /km" },
            samples[i].hr?.takeIf { it > 30 }?.let { "${it.roundToInt()} bpm" }
        ).joinToString(" · ")
        val valid = pace.filterNotNull().filter { it >= 120 }.sorted()
        if (valid.size >= 10) {
            val fast = percentile(valid, 0.03)
            val slow = percentile(valid, 0.97)
            Card(title = "Allure") {
                // The axis is inverted: faster is higher
                LineChart(listOf(Series(pace.map { it?.let { p -> -p.coerceIn(fast, slow) } }, pal.accent, fill = true)), -slow, -fast, labels, topLabel = if (sel == null) "${Fmt.clock(fast)} à ${Fmt.clock(slow)} /km" else null, selected = sel, readout = sel?.let { pointText(it) }, onSelect = { sel = it })
            }
        }
    }
    val hr = smooth(samples.map { it.hr?.takeIf { v -> v > 30 } }, 5)
    val hrValid = hr.filterNotNull().sorted()
    if (hrValid.size >= 10) {
        val lo = percentile(hrValid, 0.02)
        val hi = percentile(hrValid, 0.99)
        Card(title = "Fréquence cardiaque") {
            LineChart(listOf(Series(hr, pal.bad, fill = true)), lo, hi, labels, topLabel = if (sel == null) "${lo.roundToInt()} à ${hi.roundToInt()} bpm" else null, selected = sel, readout = sel?.let { i -> listOfNotNull(samples[i].d?.let { "${Fmt.num(it / 1000, 2)} km" }, hr.getOrNull(i)?.let { "${it.roundToInt()} bpm" }).joinToString(" · ") }, onSelect = { sel = it })
        }
    }
    val ele = smooth(samples.map { it.ele }, 5)
    val eleValid = ele.filterNotNull()
    if (showAltitude && eleValid.size >= 10 && eleValid.max() - eleValid.min() >= 5) {
        Card(title = "Altitude") {
            LineChart(listOf(Series(ele, pal.good, fill = true)), eleValid.min(), eleValid.max(), labels, topLabel = if (sel == null) "${eleValid.min().roundToInt()} à ${eleValid.max().roundToInt()} m" else null, selected = sel, readout = sel?.let { i -> listOfNotNull(samples[i].d?.let { "${Fmt.num(it / 1000, 2)} km" }, ele.getOrNull(i)?.let { "${it.roundToInt()} m" }).joinToString(" · ") }, onSelect = { sel = it })
        }
    }
}

/** One table row: the first column is the narrowest. */
@Composable
private fun TableRow(cells: List<String>, header: Boolean = false, muted: Boolean = false, emphasize: Int = -1, colors: Map<Int, androidx.compose.ui.graphics.Color> = emptyMap(), weights: List<Float>? = null) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        cells.forEachIndexed { i, text ->
            Text(
                text,
                Modifier.weight(weights?.getOrNull(i) ?: if (i == 0) 0.7f else 1f),
                fontSize = 13.sp,
                fontWeight = if (header || i == emphasize) FontWeight.Medium else FontWeight.Normal,
                color = colors[i] ?: if (header || muted) pal.muted else pal.text
            )
        }
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(LocalPal.current.border))

/** The name, description and labels Eloi gave the outing on Strava. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StravaCard(s: StravaActivity) {
    val pal = LocalPal.current
    Card(title = "Strava") {
        if (s.name.isNotBlank()) Text(s.name, fontWeight = FontWeight.SemiBold, color = pal.text, fontSize = 15.sp, lineHeight = 21.sp)
        if (s.description.isNotBlank()) Text(s.description, Modifier.padding(top = 6.dp), color = pal.muted, fontSize = 14.sp, lineHeight = 20.sp)
        if (s.labels.isNotEmpty()) {
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                s.labels.forEach { l -> Text(StravaSync.labelFr(l), Modifier.clip(RoundedCornerShape(50)).background(pal.accent.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp), color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
            }
        }
    }
}

@Composable
internal fun IntervalCard(analysis: IntervalAnalysis, notes: List<String> = emptyList()) {
    val pal = LocalPal.current
    FoldCard(title = "Splits de la séance" + if (analysis.structured) " (séance programmée)" else "") {
        notes.forEach { Text(it, Modifier.padding(bottom = 12.dp), color = pal.warn, fontSize = 13.sp, lineHeight = 18.sp) }
        analysis.groups.forEachIndexed { gi, g ->
            if (gi > 0) Box(Modifier.padding(vertical = 14.dp)) { Divider() }
            Text(
                "${g.reps.size} × ${g.label}" + (g.recovery?.let { " (r : ${it.label})" } ?: ""),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = pal.text
            )
            Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Column(Modifier.weight(1f)) {
                    Muted("Allure moyenne")
                    Text(Fmt.pace(g.avgSpeed), fontWeight = FontWeight.SemiBold, color = pal.text)
                }
                Column(Modifier.weight(1f)) {
                    Muted("FC moyenne")
                    Text(g.avgHr?.let { "$it bpm" } ?: "–", fontWeight = FontWeight.SemiBold, color = pal.text)
                }
            }
            Column(Modifier.padding(top = 12.dp)) {
                TableRow(listOf("Rép.", if (g.timeBased) "Distance" else "Temps", "Allure", "Écart", "FC moy."), header = true)
                Divider()
                g.reps.forEach { r ->
                    val speed = requireNotNull(r.lap.distance) / requireNotNull(r.lap.duration)
                    // Seconds per km versus the group average: negative = faster
                    val delta = (1000 / speed - 1000 / g.avgSpeed).roundToInt()
                    TableRow(
                        listOf(
                            "${r.rep}",
                            if (g.timeBased) Fmt.km(r.lap.distance) else Fmt.clock(r.lap.duration),
                            Fmt.pace(speed),
                            if (delta == 0) "=" else "${if (delta > 0) "+" else "−"}${abs(delta)} s/km",
                            r.lap.averageHr?.roundToInt()?.toString() ?: "–"
                        ),
                        emphasize = 2,
                        colors = mapOf(3 to if (delta < 0) pal.good else if (delta > 0) pal.warn else pal.muted)
                    )
                }
            }
        }
    }
}

/** The effect levels Garmin gives a session, from the gentlest to the hardest. */
private val effectLadder = listOf("RECOVERY", "BASE", "TEMPO", "LACTATE_THRESHOLD", "VO2MAX", "ANAEROBIC_CAPACITY", "SPRINT")

private fun effectLevel(key: String) = when (key.removePrefix("AEROBIC_")) {
    "SPEED" -> effectLadder.indexOf("ANAEROBIC_CAPACITY")
    else -> effectLadder.indexOf(key.removePrefix("AEROBIC_"))
}

/** The ladder: one segment per level, the session's one lit. */
@Composable
private fun EffectLadder(level: Int) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        effectLadder.indices.forEach { i ->
            val lit = i == level
            Box(
                Modifier.weight(1f).height(if (lit) 18.dp else 10.dp).clip(RoundedCornerShape(50))
                    .background(if (i <= level) pal.accent.copy(alpha = if (lit) 1f else 0.55f) else pal.muted.copy(alpha = 0.25f))
            )
        }
    }
}

/** Five segments filled up to the score (0 to 5). */
@Composable
private fun Segments(value: Double, color: androidx.compose.ui.graphics.Color) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 0 until 5) {
            val fill = (value - i).coerceIn(0.0, 1.0).toFloat()
            Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(50)).background(pal.muted.copy(alpha = 0.25f))) {
                if (fill > 0f) Box(Modifier.fillMaxWidth(fill).height(10.dp).background(color))
            }
        }
    }
}

/** The effect on screen is a ladder with the session's level lit; the scores, load and zones are behind the "i". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrainingEffectCard(a: ActivityRow) {
    val pal = LocalPal.current
    var open by remember { mutableStateOf(false) }
    val label = a.teLabel?.let { teLabel(it) }
    Card(
        title = "Effet de l'entraînement",
        action = { Icon(Icons.Outlined.Info, "Détail", Modifier.size(22.dp).clip(CircleShape).clickable { open = true }, tint = pal.muted) }
    ) {
        Column(Modifier.clickable { open = true }) {
            Text(label ?: "Voir le détail", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (label != null) pal.text else pal.accent)
            a.teLabel?.let { effectLevel(it).takeIf { l -> l >= 0 } }?.let { Box(Modifier.padding(top = 10.dp)) { EffectLadder(it) } }
        }
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            containerColor = pal.card,
            titleContentColor = pal.text,
            textContentColor = pal.text,
            confirmButton = { TextButton({ open = false }) { Text("Fermer") } },
            title = { Text(label ?: "Effet de l'entraînement", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    a.teLabel?.let { key ->
                        Text(teExplanation(key), color = pal.text, fontSize = 14.sp, lineHeight = 20.sp)
                        val works = teWorks(key)
                        if (works.isNotEmpty()) {
                            Column {
                                Muted("Ce que ça fait travailler", Modifier.padding(bottom = 6.dp), size = 14)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    works.forEach { w -> Text(w, Modifier.clip(RoundedCornerShape(50)).background(pal.accent.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp), color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                                }
                            }
                        }
                    }
                    a.aerobicTe?.let {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Muted("Aérobie", size = 14)
                                Text(Fmt.num(it), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = pal.text)
                            }
                            Segments(it, pal.accent)
                        }
                    }
                    a.anaerobicTe?.let {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Muted("Anaérobie", size = 14)
                                Text(Fmt.num(it), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = pal.text)
                            }
                            Segments(it, pal.violet)
                        }
                    }
                }
            }
        )
    }
}

/** What the effect trains, in a few words each. */
private fun teWorks(key: String): List<String> = when (key.removePrefix("AEROBIC_")) {
    "RECOVERY" -> listOf("Circulation", "Récupération des muscles")
    "BASE" -> listOf("Endurance de fond", "Graisses comme carburant", "Capillaires")
    "TEMPO" -> listOf("Allure soutenue", "Efficacité du cœur", "Endurance musculaire")
    "LACTATE_THRESHOLD" -> listOf("Seuil lactique", "Élimination du lactate", "Endurance à allure rapide")
    "VO2MAX" -> listOf("Cœur (débit max)", "Transport de l'oxygène", "Muscles qui l'utilisent", "Économie de course")
    "ANAEROBIC_CAPACITY" -> listOf("Fibres rapides", "Énergie sans oxygène", "Tolérance à l'acidité")
    "SPEED" -> listOf("Fibres rapides", "Foulée", "Coordination")
    "SPRINT" -> listOf("Puissance", "Fibres rapides", "Foulée")
    else -> emptyList()
}

private fun teExplanation(key: String) = when (key.removePrefix("AEROBIC_")) {
    "NO_BENEFIT", "UNKNOWN" -> "Trop court ou trop léger pour avoir un effet."
    "RECOVERY" -> "Séance très facile : elle aide à récupérer."
    "BASE" -> "Endurance facile : elle construit la base."
    "TEMPO" -> "Allure soutenue mais tenable longtemps."
    "LACTATE_THRESHOLD" -> "Travail au seuil : repousse l'allure que tu tiens longtemps."
    "VO2MAX" -> "Proche de ton maximum : relève ton VO2 max, l'oxygène que ton corps sait utiliser."
    "ANAEROBIC_CAPACITY" -> "Efforts courts et très intenses."
    "SPEED" -> "Vitesse pure, efforts courts et rapides."
    "SPRINT" -> "Efforts maximaux très courts."
    else -> "Effet principal de la séance selon Garmin."
}

/** Garmin's label ("AEROBIC_BASE" and "AEROBIC_TEMPO" come with a prefix), as the web app showed it. */
internal fun teLabel(key: String) = when (key.removePrefix("AEROBIC_")) {
    "NO_BENEFIT", "UNKNOWN" -> "Aucun bénéfice"
    "RECOVERY" -> "Récupération"
    "BASE" -> "Endurance de base"
    "TEMPO" -> "Tempo"
    "LACTATE_THRESHOLD" -> "Seuil lactique"
    "VO2MAX" -> "VO2 max"
    "ANAEROBIC_CAPACITY" -> "Capacité anaérobie"
    "SPEED" -> "Vitesse"
    "SPRINT" -> "Sprint"
    else -> key.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
internal fun SplitsCard(splits: List<Split>, running: Boolean) {
    FoldCard(title = "Temps intermédiaires (par km)") {
        TableRow(listOf("Km", "Temps", if (running) "Allure" else "Vitesse", "FC moy.", "D+"), header = true)
        Divider()
        splits.forEach { s ->
            val speed = if (s.duration > 0) s.distance / s.duration else null
            TableRow(
                listOf(
                    if (s.distance < 999) Fmt.num(s.km - 1 + s.distance / 1000, 2) else s.km.toString(),
                    Fmt.clock(s.duration),
                    if (running) Fmt.pace(speed) else Fmt.speed(speed),
                    s.averageHr?.toString() ?: "–",
                    "${s.elevationGain.roundToInt()} m"
                ),
                emphasize = 2
            )
        }
    }
}

/** Nothing selected: every lap. Otherwise only the selected effort types and recovery types, nothing around them. */
private fun lapVisible(laps: List<LapInfo>, i: Int, groups: Set<Int>, kinds: Set<Int>): Boolean {
    if (groups.isEmpty() && kinds.isEmpty()) return true
    val info = laps[i]
    return when (info.role) {
        LapRole.WORK -> info.group?.let { it in groups } == true
        LapRole.RECOVERY -> info.kind?.let { it in kinds } == true
        else -> false
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LapsCard(laps: List<LapInfo>, analysis: IntervalAnalysis?, running: Boolean) {
    val pal = LocalPal.current
    var groups by remember(analysis) { mutableStateOf(emptySet<Int>()) }
    var kinds by remember(analysis) { mutableStateOf(emptySet<Int>()) }
    fun toggle(set: Set<Int>, i: Int) = if (i in set) set - i else set + i
    val shown = laps.indices.filter { lapVisible(laps, it, groups, kinds) }
    FoldCard(title = "Tours (montre)") {
        if (analysis != null && (analysis.groups.size > 1 || analysis.recoveryKinds.size > 1)) {
            if (analysis.groups.size > 1) {
                Muted("Efforts")
                FlowRow(Modifier.padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    analysis.groups.forEachIndexed { gi, g -> Chip("${g.reps.size} × ${g.label}", gi in groups) { groups = toggle(groups, gi) } }
                }
            }
            if (analysis.recoveryKinds.size > 1) {
                Muted("Récups")
                FlowRow(Modifier.padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    analysis.recoveryKinds.forEachIndexed { ki, k -> Chip("${k.label} (${k.laps.size})", ki in kinds) { kinds = toggle(kinds, ki) } }
                }
            }
            val efforts = shown.map { laps[it] }.filter { it.role == LapRole.WORK }.map { it.lap }
            if ((groups.isNotEmpty() || kinds.isNotEmpty()) && efforts.isNotEmpty()) {
                val speed = efforts.sumOf { it.distance ?: 0.0 } / efforts.sumOf { it.duration ?: 0.0 }
                val hrs = efforts.mapNotNull { it.averageHr }
                Muted(
                    "${efforts.size} effort${if (efforts.size > 1) "s" else ""} : allure moyenne ${if (running) Fmt.pace(speed) else Fmt.speed(speed)}" +
                        (if (hrs.isNotEmpty()) ", FC ${hrs.average().roundToInt()} bpm" else ""),
                    Modifier.padding(bottom = 6.dp),
                    size = 13
                )
            }
        }
        val weights = if (analysis != null) listOf(0.4f, 1.75f, 0.85f, 0.8f, 1.2f, 0.6f) else null
        TableRow(listOfNotNull("N°", if (analysis != null) "Type" else null, "Dist.", "Temps", if (running) "Allure" else "Vitesse", "FC"), header = true, weights = weights)
        Divider()
        shown.forEach { i ->
            val info = laps[i]
            val l = info.lap
            val role = if (analysis != null) {
                if (info.role == LapRole.WORK && info.group != null) {
                    "${analysis.groups[info.group!!].label} n°${info.rep}"
                } else if (info.role == LapRole.RECOVERY && info.kind != null) {
                    "Récup ${analysis.recoveryKinds[info.kind!!].label}"
                } else {
                    info.role.label
                }
            } else {
                null
            }
            TableRow(
                listOfNotNull(
                    "${i + 1}",
                    role,
                    Fmt.km(l.distance),
                    Fmt.clock(l.duration),
                    if (running) Fmt.pace(l.averageSpeed) else Fmt.speed(l.averageSpeed),
                    l.averageHr?.roundToInt()?.toString() ?: "–"
                ),
                muted = analysis != null && info.role != LapRole.WORK,
                emphasize = if (analysis != null) 4 else 3,
                colors = if (analysis != null && info.role == LapRole.WORK) mapOf(1 to pal.accent) else emptyMap(),
                weights = weights
            )
        }
    }
}
