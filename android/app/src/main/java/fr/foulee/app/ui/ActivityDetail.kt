package fr.foulee.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.foulee.app.data.ActivityDetail
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.Analysis
import fr.foulee.app.domain.Categories
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.IntervalAnalysis
import fr.foulee.app.domain.Intervals
import fr.foulee.app.domain.LapInfo
import fr.foulee.app.domain.LapRole
import fr.foulee.app.domain.RecoveryCheck
import fr.foulee.app.domain.SessionAnalysis
import fr.foulee.app.domain.SessionRemark
import fr.foulee.app.domain.Splits
import fr.foulee.app.domain.StravaText
import fr.foulee.app.domain.StravaTextBuilder
import fr.foulee.app.domain.StravaTexts
import fr.foulee.app.domain.StravaTitle
import fr.foulee.app.domain.WeekReview
import fr.foulee.app.domain.WeekReviews
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class Cell(val key: String, val label: String, val value: String, val clickable: Boolean = true)

/** What the phone keeps about one activity, with the curves and the GPS track when they are stored (or loaded on demand). */
/** An outing only Strava knows: what the server gave (name, description, labels) and the few numbers, without analysis, curves or load. */
@Composable
private fun StravaOnlyDetail(a: ActivityRow, onBack: () -> Unit) {
    val pal = LocalPal.current
    val s = a.strava ?: return
    Page {
        Row(Modifier.clickable(onClick = onBack), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp), tint = pal.accent)
            Text("Activités", Modifier.padding(start = 6.dp), color = pal.accent, fontWeight = FontWeight.Medium)
        }
        Column {
            Text("${Fmt.typeLabel(a.type)} · Strava seulement", color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(a.title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = pal.text, lineHeight = 30.sp)
            Muted("${Fmt.longDate(LocalDate.parse(a.startLocal.take(10))).lowercase()} à ${a.startLocal.drop(11).take(5)}", Modifier.padding(top = 4.dp), size = 14)
        }
        Card {
            val cells = listOfNotNull(
                (a.distance?.takeIf { it > 0 })?.let { "Distance" to Fmt.km(it) },
                a.duration?.let { "Durée" to Fmt.clock(it) },
                (a.averageSpeed?.takeIf { a.isRun })?.let { "Allure" to Fmt.pace(it) },
                (a.elevation?.takeIf { it >= 50 })?.let { "Dénivelé" to "${it.roundToInt()} m" }
            )
            cells.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (label, value) ->
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Muted(label)
                            Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
                        }
                    }
                    if (pair.size == 1) Box(Modifier.weight(1f)) {}
                }
            }
            Muted("Cette sortie n'est pas sur Garmin : pas d'analyse ni de charge.", Modifier.padding(top = 6.dp, start = 10.dp))
        }
        StravaCard(s)
    }
}

@Composable
fun ActivityDetailScreen(state: AppState, snap: Snapshot, opened: ActivityRow, onBack: () -> Unit) {
    // The row handed over can be older than the data: a choice made here (type, recovery) shows at once
    val a = snap.activities.firstOrNull { it.id == opened.id } ?: opened
    if (a.id < 0) {
        StravaOnlyDetail(a, onBack)
        return
    }
    val pal = LocalPal.current
    val scope = rememberCoroutineScope()
    var detail by remember(a.id) { mutableStateOf<ActivityDetail?>(null) }
    var checked by remember(a.id) { mutableStateOf(false) }
    var loading by remember(a.id) { mutableStateOf(false) }
    var error by remember(a.id) { mutableStateOf<String?>(null) }
    var metric by remember(a.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(a.id) {
        detail = withContext(Dispatchers.IO) { state.storedDetail(a.id) }
        checked = true
    }

    val analysis = snap.analysis
    val intervals = remember(detail, a.recoveryModes) { detail?.laps?.let { Intervals.analyze(it, a.recoveryModes) } }
    // Analysis of an interval session: only needs the laps, the curve adds the heart-rate recovery
    // Set once the analysis was looked for: a session known by its title alone (Strava, hills) has none
    var analysisDone by remember(a.id) { mutableStateOf(false) }
    val sessionAnalysis by produceState<SessionAnalysis?>(null, a.id, detail, snap) {
        value = withContext(Dispatchers.IO) {
            val laps = detail?.laps ?: state.lapsOf(a.id)
            if (laps == null || a.intervalTitle == null) null else snap.history.analyze(a.id, detail?.samples ?: emptyList(), laps)
        }
        // Unconditional: this block does not restart when `checked` flips, and the loading line already waits for it
        analysisDone = true
    }
    val remark = remember(sessionAnalysis) { SessionRemark.of(sessionAnalysis) }
    // On a Sunday run: the review of the week, also written in the Strava description
    val weekReview = remember(a.id, snap) { LocalDate.parse(a.startLocal.take(10)).takeIf { WeekReviews.carriesReview(a, snap.activities) }?.let { WeekReviews.of(it, snap.activities, analysis, snap.history) } }
    val raceDay = remember(a.id, snap) { WeekReviews.isRaceDay(a, snap.activities) }
    val weekPoint = analysis.load.firstOrNull { it.date == a.startLocal.take(10) }
    val cells = listOfNotNull(
        Cell("distance", "Distance", Fmt.km(a.distance), false),
        Cell("duration", "Durée", Fmt.clock(a.duration), false),
        Cell("pace", if (a.isRun) "Allure" else "Vitesse", if (a.isRun) Fmt.pace(a.averageSpeed) else Fmt.speed(a.averageSpeed)).takeIf { a.isRun },
        Cell("speed", "Vitesse", Fmt.speed(a.averageSpeed), false).takeIf { !a.isRun },
        a.averageHr?.let { Cell("hr", "FC moyenne", "${it.roundToInt()} bpm") },
        analysis.globalLoadOn(a)?.let { Cell("week", "Charge globale", "${Fmt.num(it)} / 20") },
        // Elevation only matters when there is some
        a.elevation?.takeIf { it >= 100 }?.let { Cell("elevation", "Dénivelé", "${it.roundToInt()} m", false) }
    )

    // The altitude curve only when this outing climbs much more than usual, or when the whole week does
    val showAltitude = remember(a.id, snap) { hilly(a, snap.activities) }
    var infoOpen by remember(a.id) { mutableStateOf(false) }
    val accordion = remember(a.id) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    if (infoOpen) InfoDialog(state, a, detail, intervals, textOf = { buildText(a, intervals, analysis, remark, weekReview, raceDay) }) { infoOpen = false }

    androidx.compose.runtime.CompositionLocalProvider(LocalAccordion provides accordion) {
        Page {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).then(if (pal.neo) Modifier.background(pal.yellow).border(pal.outline, pal.border, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 6.dp) else Modifier).clickable(onClick = onBack),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp), tint = if (pal.neo) pal.ink else pal.accent)
                    Text(if (pal.neo) "ACTIVITÉS" else "Activités", Modifier.padding(start = 6.dp), color = if (pal.neo) pal.ink else pal.accent, fontWeight = if (pal.neo) FontWeight.Black else FontWeight.Medium)
                }
                val iShape = if (pal.neo) RoundedCornerShape(10.dp) else androidx.compose.foundation.shape.CircleShape
                Box(
                    Modifier.size(if (pal.neo) 38.dp else 34.dp).clip(iShape).then(if (pal.neo) Modifier.background(pal.sky).border(pal.outline, pal.border, iShape) else Modifier.background(pal.accent.copy(alpha = 0.14f))).clickable { infoOpen = true },
                    contentAlignment = Alignment.Center
                ) { Text("i", color = if (pal.neo) pal.ink else pal.accent, fontSize = 16.sp, fontWeight = if (pal.neo) FontWeight.Black else FontWeight.Bold, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic) }
            }
            Column {
                if (pal.neo) {
                    Text(Categories.label(a.category).uppercase(), Modifier.clip(RoundedCornerShape(50)).background(categoryColor(pal, a.category)).border(2.dp, pal.border, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp), color = pal.ink, fontSize = 12.sp, fontWeight = FontWeight.Black)
                } else {
                    Text(Fmt.typeLabel(a.type), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Text(a.title, Modifier.padding(top = if (pal.neo) 6.dp else 0.dp), fontSize = if (pal.neo) 26.sp else 24.sp, fontWeight = if (pal.neo) FontWeight.Black else FontWeight.SemiBold, color = pal.text, lineHeight = 30.sp)
                if (checked && intervals == null && a.intervalTitle != null && a.intervalTitle == a.strava?.let { s -> StravaTitle.parse(s.name, s.description, s.labels)?.let { StravaTitle.render(it) } }) {
                    Muted("d'après ton titre Strava", Modifier.padding(top = 4.dp), size = 13)
                }
                Muted("${Fmt.longDate(LocalDate.parse(a.startLocal.take(10))).lowercase()} à ${a.startLocal.drop(11).take(5)}", Modifier.padding(top = 4.dp), size = 14)
                Box(Modifier.padding(top = 10.dp)) { CategoryPicker(state, a) }
                remark?.let { SessionRemarkLine(it, Modifier.padding(top = 12.dp)) }
            }

            Card {
                cells.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { c ->
                            val selected = metric == c.key
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) pal.accent.copy(alpha = 0.1f) else androidx.compose.ui.graphics.Color.Transparent)
                                    .then(if (c.clickable) Modifier.clickable { metric = if (selected) null else c.key } else Modifier)
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Muted(c.label)
                                    if (c.clickable) Icon(Icons.Filled.ExpandMore, null, Modifier.padding(start = 2.dp).size(14.dp), tint = if (selected) pal.accent else pal.neutral)
                                }
                                Text(c.value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = if (selected) pal.accent else pal.text)
                            }
                        }
                        if (pair.size == 1) Box(Modifier.weight(1f)) {}
                    }
                }
                weekPoint?.let { Muted("Semaine qui finit ce jour-là : ${Math.round(it.weekKm)} km et ${it.weekSessions} séance${if (it.weekSessions > 1) "s" else ""}.", Modifier.padding(top = 8.dp, start = 10.dp)) }
            }

            metric?.let { key ->
                insight(key, a, snap, sessionAnalysis)?.let { i ->
                    Card(highlight = true) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (i.percent != null) Gauge(i.percent, i.gaugeLabel, 150.dp)
                            Text(i.text, Modifier.padding(top = if (i.percent != null) 8.dp else 0.dp), color = pal.text, textAlign = TextAlign.Start, lineHeight = 21.sp, fontSize = 14.sp)
                            i.zoneValue?.let { LoadZoneGauge(it, Modifier.padding(top = 16.dp)) }
                            if (i.parts.isNotEmpty()) InsightParts(i.parts)
                        }
                    }
                }
            }

            // Nothing else shows for a moment while the curves and the analysis load from the base
            if (!checked || (a.intervalTitle != null && !analysisDone)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Muted("Chargement…", Modifier.padding(start = 10.dp), size = 14)
                }
            }
            sessionAnalysis?.let { SessionAnalysisCard(it) }
            weekReview?.let { WeekReviewCard(it) }
            intervals?.let { iv -> IntervalCard(iv, remember(detail) { detail?.let { Intervals.notes(it.laps, it.samples) } ?: emptyList() }) }
            detail?.let { Curves(it, a, showAltitude) }
            if (a.teLabel != null || a.aerobicTe != null) TrainingEffectCard(a)
            // Kilometer splits mean little on an interval session: the reps table replaces them
            detail?.let { d ->
                val splits = remember(d) { Splits.compute(d.samples) }
                if (splits.isNotEmpty() && intervals == null) SplitsCard(splits, a.isRun)
                val lapRows = intervals?.laps ?: d.laps.map { LapInfo(it, LapRole.OTHER) }
                // What the app would write on Strava for this session, folded, just before the watch laps
                buildText(a, intervals, analysis, remark, weekReview, raceDay)?.let { text ->
                    FoldCard(title = "Texte pour Strava") {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.track).padding(12.dp)) {
                                Text(text.name, color = pal.text, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                                Text(text.description, Modifier.padding(top = 8.dp), color = pal.muted, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                        TextActions(state, a, if (text.interval) intervals else null, text)
                    }
                }
                if (lapRows.size > 1) LapsCard(lapRows, intervals, a.isRun)
            }

            if (checked && detail == null && (a.distance ?: 0.0) >= 1000) {
                Card {
                    Muted("La courbe, le tracé GPS et les tours de cette activité ne sont pas encore sur le téléphone.", size = 14)
                    Button(
                        {
                            loading = true
                            error = null
                            scope.launch {
                                try {
                                    detail = withContext(Dispatchers.IO) { state.fetchDetail(a.id) }
                                    state.reload()
                                } catch (e: Exception) {
                                    error = e.message ?: e.javaClass.simpleName
                                } finally {
                                    loading = false
                                }
                            }
                        },
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        enabled = !loading
                    ) {
                        if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = pal.card)
                        Text(if (loading) "Chargement…" else "Charger la courbe, le tracé et les tours", Modifier.padding(start = if (loading) 8.dp else 0.dp))
                    }
                    error?.let { Text(it, Modifier.padding(top = 8.dp), color = pal.bad, fontSize = 14.sp) }
                }
            }
        }
    }
}

/** The title and description the app would put on Strava for this session, or null when it has none. */
private fun buildText(a: ActivityRow, intervals: IntervalAnalysis?, analysis: Analysis, remark: String?, week: WeekReview?, raceDay: Boolean): StravaText? = when {
    // Nothing is written on Strava for a race, even one with a session title: same as the PC
    a.category == "competition" -> null
    a.intervalTitle != null -> intervals?.let { StravaTextBuilder.build(it, analysis.globalLoadOn(a), remark, a.speciality, week, (if (raceDay) null else RecoveryCheck.line(StravaTexts.readinessOf(a, analysis)))) }
    a.isRun && a.category in setOf("easy", "long") -> StravaTextBuilder.buildEasy(a, analysis.globalLoadOn(a), week, (if (raceDay) null else RecoveryCheck.line(StravaTexts.readinessOf(a, analysis))))
    else -> null
}

/** True when this outing climbs much more than the usual ones, or when the 7 days ending with it climb much more than the usual week. */
private fun hilly(a: ActivityRow, all: List<ActivityRow>): Boolean {
    val runs = all.filter { it.isRun && it.id > 0 }
    val usual = runs.mapNotNull { it.elevation }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
    val own = a.elevation ?: 0.0
    if (own >= 60 && own >= 2.5 * usual) return true
    val day = LocalDate.parse(a.startLocal.take(10))
    fun weekEnding(d: LocalDate) = runs.filter {
        val x = LocalDate.parse(it.startLocal.take(10))
        !x.isAfter(d) && x.isAfter(d.minusDays(7))
    }.sumOf { it.elevation ?: 0.0 }
    val before = (1..8).map { weekEnding(day.minusDays(7L * it)) }
    val usualWeek = before.average()
    val week = weekEnding(day)
    return week >= 300 && week >= 1.5 * usualWeek
}
