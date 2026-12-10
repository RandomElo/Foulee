package fr.foulee.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

/** True when a page is shown inside another scrolling page (Health and Load share the Forme tab): it then draws no scroll of its own. */
val LocalEmbedded = androidx.compose.runtime.staticCompositionLocalOf { false }

/** The scroll of the page on screen, so that a section that opens low on the screen can be brought up at once (no animation). */
class PageScroll(val state: androidx.compose.foundation.ScrollState) {
    var top = 0f
    var height = 0f
}
val LocalPageScroll = androidx.compose.runtime.staticCompositionLocalOf<PageScroll?> { null }

@Composable
fun Page(content: @Composable () -> Unit) {
    if (LocalEmbedded.current) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
        return
    }
    val scroll = rememberScrollState()
    val page = remember { PageScroll(scroll) }
    RestoreScroll(scroll)
    androidx.compose.runtime.CompositionLocalProvider(LocalPageScroll provides page) {
        Column(
            Modifier.fillMaxSize().androidx_track(page).verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

/**
 * Back on a page: some cards are loaded off the main thread, so the page is first shorter than it was and the restored position
 * gets cut. It is applied again once the page is tall enough, unless a finger moved the page meanwhile.
 */
@Composable
private fun RestoreScroll(scroll: androidx.compose.foundation.ScrollState) {
    // Read during the first composition, before the first measure can cut it
    val target = remember(scroll) { scroll.value }
    LaunchedEffect(scroll) {
        if (target == 0) return@LaunchedEffect
        val moved = withTimeoutOrNull(5_000) {
            snapshotFlow { scroll.isScrollInProgress to scroll.maxValue }
                .first { (moving, max) -> moving || (max != Int.MAX_VALUE && max >= target) }.first
        }
        if (moved == false) scroll.scrollTo(target)
    }
}

private fun Modifier.androidx_track(page: PageScroll) = this.onGloballyPositioned { page.top = it.positionInRoot().y; page.height = it.size.height.toFloat() }

/* ---------- Accueil ---------- */

@Composable
fun HomeScreen(state: AppState, snap: Snapshot, onSeeAll: () -> Unit, onOpen: (ActivityRow) -> Unit) {
    val pal = LocalPal.current
    var panel by rememberSaveable { mutableStateOf("") }
    val analysis = snap.analysis
    // The form of the day needs this morning's night: without a sync of the watch there is none
    val readiness = analysis.readinessToday
    val load = analysis.today
    val hello = if (java.time.LocalTime.now().hour >= 18) "Bonsoir" else "Bonjour"

    Page {
        ProfileHeader(state, Fmt.longDate(LocalDate.now()), hello + (state.firstName?.let { " $it" } ?: ""))
        headline(analysis)?.let { Headline(it) }

        Tile(
            Icons.Filled.Route, "Cette semaine", Fmt.num(snap.weekKm), "km",
            "${snap.weekRuns} sortie${if (snap.weekRuns > 1) "s" else ""} depuis lundi · semaine dernière : ${Fmt.num(snap.lastWeekKm)} km",
            tint = pal.accent,
        )
        Tile(
            Icons.Filled.MonitorWeight, "Charge globale", analysis.globalToday?.let { Fmt.num(it) } ?: "–", "/ 20",
            "Charge 7 jours ${trend(snap.compare.delta)} vs ${Fmt.num(snap.compare.avgPoints)} les 3 semaines d'avant · voir pourquoi",
            open = panel == "load", onClick = { panel = if (panel == "load") "" else "load" },
            tint = pal.violet,
        )
        if (panel == "load") LoadPanel(snap.compare, onOpen)
        val tone = readiness?.let { if (it.score >= 66) pal.good else if (it.score >= 52) pal.neutral else if (it.score >= 38) pal.warn else pal.bad } ?: pal.good
        Tile(
            Icons.Filled.MonitorHeart, "Forme du jour", readiness?.score?.toString() ?: "–", readiness?.let { "/ 100" },
            readiness?.let { "${it.label} · sommeil, VFC, FC au repos" } ?: "Pas de nuit synchronisée ce matin : synchronise ta montre",
            open = if (readiness != null) panel == "readiness" else null, onClick = if (readiness != null) ({ panel = if (panel == "readiness") "" else "readiness" }) else null,
            tint = tone,
        )
        if (panel == "readiness" && readiness != null) ReadinessPanel(readiness)

        // Recomputed with the snapshot, so after each sync like the rest of the page
        remember(snap, LocalDate.now()) { RecoveryWeeks.of(snap.activities, snap.daily) }?.let { RecoveryWeekCard(it) }

        WeekReviews.forHome(LocalDate.now(), snap.activities, analysis, snap.history)?.let { WeekReviewCard(it) }

        LastIntervalCard(state, snap, onOpen)

        WeeklyCard(snap.weeks)

        Card(title = "Activités récentes", action = { Text("Tout voir", color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clickable(onClick = onSeeAll)) }) {
            if (snap.activities.isEmpty()) Muted("Pas encore d'activité.", size = 14)
            snap.activities.take(5).forEach { ActivityLine(it, snap.analysis.effortOf(it), onOpen) }
        }
    }
}

private fun trend(delta: Double): String {
    val r = Math.round(delta * 10) / 10.0
    return if (r == 0.0) "stable" else (if (r > 0) "↗ +" else "↘ −") + Fmt.num(Math.abs(r))
}

/** Short text under the greeting, from the readiness factors that stand out. */
private fun headline(analysis: Analysis): String? {
    val r = analysis.readinessToday ?: return null
    val top = r.factors.filter { it.key != "fatigue" && it.baselineDisplay != null }.maxByOrNull { Math.abs(it.z) }
    val bits = "Forme du jour à ${r.score}/100 : ${r.label.lowercase()}."
    return if (top != null && Math.abs(top.z) >= 0.5) "$bits ${top.label} à ${top.display}, ${top.note}." else bits
}

/** Two thin bars: the last 7 days (accent) over the average of the 3 weeks before (neutral reference). */
@Composable
private fun PairedBars(current: Double, before: Double, max: Double) {
    val pal = LocalPal.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(current to pal.accent, before to pal.neutral).forEach { (value, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(10.dp)) {
                    Box(Modifier.fillMaxWidth(((value / max).coerceIn(0.0, 1.0)).toFloat().let { if (value > 0) Math.max(it, 0.015f) else 0f }).height(10.dp).clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)).background(color))
                }
                Text(Fmt.num(value), Modifier.width(38.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, fontSize = 12.sp, color = pal.muted)
            }
        }
    }
}

@Composable
private fun LoadPanel(c: LoadComparison, onOpen: (ActivityRow) -> Unit) {
    val pal = LocalPal.current
    val max = Math.max(Math.max(c.current.points, c.avgPoints), 1.0)
    Card(title = "Ce qui fait la différence") {
        Text(c.explanation, fontWeight = FontWeight.Medium, color = pal.text, lineHeight = 22.sp)
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend("7 derniers jours", pal.accent)
            Legend("3 semaines d'avant (moyenne)", pal.neutral)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Total", Modifier.width(112.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = pal.text)
            Box(Modifier.weight(1f)) { PairedBars(c.current.points, c.avgPoints, max) }
            Text(trend(c.delta), Modifier.width(60.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, fontSize = 12.sp, color = pal.muted)
        }
        c.categories.forEach { cat ->
            Box(Modifier.fillMaxWidth().height(1.dp).background(pal.border))
            val sessions = c.current.sessions.filter { it.category == cat.category }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.width(112.dp)) {
                    Text(cat.label, fontSize = 14.sp, color = pal.text)
                    Muted("${cat.count} contre ${Fmt.num(cat.avgCount)}")
                }
                Column(Modifier.weight(1f)) {
                    PairedBars(cat.points, cat.avgPoints, max)
                    sessions.forEach { s ->
                        Text(s.activity.title, Modifier.clickable { onOpen(s.activity) }.padding(top = 3.dp), color = pal.muted, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                Text(trend(cat.delta), Modifier.width(60.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, fontSize = 12.sp, color = pal.muted)
            }
        }
        Muted("En points de charge sur 20 (20 = tes semaines les plus chargées). Le nombre à gauche compte les séances.", Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ReadinessPanel(readiness: Readiness) {
    val pal = LocalPal.current
    Card(title = "Forme du jour, facteur par facteur") {
        if (readiness.date != LocalDate.now().toString()) Muted("Dernière nuit synchronisée : ${Fmt.longDate(LocalDate.parse(readiness.date)).lowercase()}.", Modifier.padding(bottom = 8.dp))
        readiness.factors.forEach { f ->
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(f.status)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(f.label, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = pal.text)
                    Muted(f.note + (f.baselineDisplay?.let { " · habituel $it" } ?: ""))
                }
                Text(f.display, fontWeight = FontWeight.SemiBold, color = pal.text)
            }
        }
        Muted("Chaque valeur est comparée à la tienne sur les 30 derniers jours (60 pour la VFC), pas à une norme générale.", Modifier.padding(top = 8.dp))
    }
}

/** The week of nights as text, each value beside its usual one. A tap shows the nights one by one. */
@Composable
private fun RecoveryWeekCard(recovery: RecoveryWeek) {
    val pal = LocalPal.current
    var open by rememberSaveable { mutableStateOf(false) }
    val color = when (recovery.state) { "normal" -> pal.good; "watch" -> pal.warn; "degraded" -> pal.bad; else -> pal.muted }
    Card(
        title = "Récup · 7 nuits", onClick = { open = !open },
        action = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                Text(recovery.stateLabel, Modifier.padding(start = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text, maxLines = 1)
                Icon(Icons.Filled.ExpandMore, if (open) "Replier les nuits" else "Voir les nuits", Modifier.size(18.dp).rotate(if (open) 180f else 0f), tint = pal.muted)
            }
        },
    ) {
        Muted(recovery.period, Modifier.padding(bottom = 6.dp))
        recovery.lines.forEach { l ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(l.label, Modifier.weight(1f), fontSize = 13.sp, color = pal.text, maxLines = 1)
                Text(l.value, Modifier.weight(0.85f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text, maxLines = 1)
                Text("habituel ${l.usual}", Modifier.weight(1.35f), fontSize = 12.sp, color = pal.muted, maxLines = 1)
            }
        }
        if (recovery.low.isNotEmpty()) Column(Modifier.padding(top = 6.dp)) {
            recovery.low.forEach { Text("Nuit basse : $it", fontSize = 13.sp, color = pal.text, maxLines = 1) }
        }
        if (open) {
            Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(pal.border))
            NightRow("Nuit", "VFC", "FC repos", "Sommeil", pal.muted, FontWeight.Normal)
            recovery.nights.forEach { NightRow(it.day, it.hrv, it.restingHr, it.sleep, pal.text, if (it.low) FontWeight.Bold else FontWeight.Normal) }
        }
    }
}

@Composable
private fun NightRow(day: String, hrv: String, restingHr: String, sleep: String, color: androidx.compose.ui.graphics.Color, weight: FontWeight) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        listOf(day, hrv, restingHr, sleep).forEach { Text(it, Modifier.weight(1f), fontSize = 13.sp, color = color, fontWeight = weight, maxLines = 1) }
    }
}

@Composable
private fun WeeklyCard(weeks: List<Week>) {
    val pal = LocalPal.current
    var selected by remember(weeks.size) { mutableIntStateOf(weeks.size - 1) }
    val week = weeks[selected]
    val top = Math.max(Math.ceil((weeks.maxOf { it.distance }) / 10_000.0) * 10.0, 10.0)
    val labels = weeks.indices.filter { it == 0 || weeks[it].start.month != weeks[it - 1].start.month }.filter { it % 1 == 0 }.let { list -> list.filterIndexed { k, i -> k == 0 || i - list[k - 1] >= 3 } }.map { it to Fmt.month(weeks[it].start) }
    Card(title = "Course à pied, 6 derniers mois") {
        Text(if (selected == weeks.size - 1) "Cette semaine" else "Semaine du ${Fmt.dayMonth(week.start)}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = pal.text)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            listOf("Distance" to "${Fmt.num(week.distance / 1000)} km", "Temps" to Fmt.hoursMinutes(week.duration), "Dénivelé" to "${Math.round(week.elevation)} m").forEach { (l, v) ->
                Column(Modifier.weight(1f)) {
                    Muted(l)
                    Text(v, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
                }
            }
        }
        Muted("${week.count} sortie${if (week.count > 1) "s" else ""}", Modifier.padding(top = 4.dp, bottom = 8.dp))
        LineChart(listOf(Series(weeks.map { it.distance / 1000 }, pal.accent, fill = true)), 0.0, top, labels, selected = selected, onSelect = { selected = it })
    }
}

/* ---------- Activités ---------- */

private fun iconOf(type: String): ImageVector = when {
    type.contains("trail") || type.contains("hiking") -> Icons.Filled.Hiking
    type.contains("running") -> Icons.Filled.DirectionsRun
    type.contains("cycl") || type.contains("biking") -> Icons.Filled.DirectionsBike
    type.contains("strength") -> Icons.Filled.FitnessCenter
    type.contains("yoga") || type.contains("pilates") -> Icons.Filled.SelfImprovement
    else -> Icons.Filled.EmojiEvents
}

/** One color per kind of session, the same in the list, the sheet and the choice of the type. */
fun categoryColor(pal: Pal, category: String) = when (category) {
    "interval" -> pal.pink
    "long" -> pal.sky
    "competition" -> pal.yellow
    "easy" -> pal.mint
    else -> pal.lilac
}

@Composable
fun ActivityLine(a: ActivityRow, effort: Double? = null, onOpen: (ActivityRow) -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().clickable { onOpen(a) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (pal.neo) categoryColor(pal, a.category) else pal.accent.copy(alpha = 0.1f))
                .then(if (pal.neo) Modifier.border(2.dp, pal.border, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(iconOf(a.type), null, Modifier.size(20.dp), tint = if (pal.neo) pal.ink else pal.accent)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(a.title, fontWeight = FontWeight.Medium, maxLines = 2, color = pal.text)
            Muted("${Categories.label(a.category)} · ${Fmt.date(a.startLocal)}" + if (a.id < 0) " · Strava seulement" else "")
        }
        Column(horizontalAlignment = Alignment.End) {
            // A Strava-only outing without distance (weight training) shows its duration alone, not "0 km" and "n/d"
            if (a.id < 0 && (a.distance ?: 0.0) <= 0) Text(Fmt.clock(a.duration), fontWeight = FontWeight.SemiBold, color = pal.text)
            else {
                Text(Fmt.km(a.distance), fontWeight = FontWeight.SemiBold, color = pal.text)
                Muted("${Fmt.clock(a.duration)} · ${if (a.isRun) Fmt.pace(a.averageSpeed) else Fmt.speed(a.averageSpeed)}")
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = pal.neutral)
    }
}

@Composable
fun ActivitiesScreen(snap: Snapshot, onReview: () -> Unit, onOpen: (ActivityRow) -> Unit) {
    val toReview = remember(snap) { Review.list(snap.activities, snap.analysis).size }
    var filter by rememberSaveable { mutableStateOf("all") }
    // The outings only Strava knows are listed with the others, sorted by date
    val everything = remember(snap) { (snap.activities + snap.stravaOnly).sortedByDescending { it.startLocal } }
    val counts = everything.groupingBy { it.category }.eachCount()
    val list = if (filter == "all") everything else everything.filter { it.category == filter }
    val neoStyle = LocalPal.current.neo
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(Modifier.padding(top = 20.dp)) {
                Section("Activités", "${snap.activities.size} activités synchronisées" + if (snap.stravaOnly.isNotEmpty()) ", ${snap.stravaOnly.size} seulement sur Strava" else "")
                if (toReview > 0) Row(
                    Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(12.dp)).background(LocalPal.current.warn.copy(alpha = 0.14f)).clickable(onClick = onReview).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("À classer : $toReview course${if (toReview > 1) "s" else ""} ressemble${if (toReview > 1) "nt" else ""} à une compétition", color = LocalPal.current.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Toutes (${everything.size})", filter == "all") { filter = "all" }
                    Categories.all.filter { (counts[it] ?: 0) > 0 }.forEach { c -> Chip("${Categories.label(c)} (${counts[c]})", filter == c) { filter = c } }
                }
            }
        }
        // Grouped by week, with the distance of the week
        // Latest week first, Monday on top inside a week; the current week is there even when empty (not under a filter)
        val current = LocalDate.now().let { d -> d.minusDays(d.dayOfWeek.value - 1L) }
        val grouped = list.sortedBy { it.startLocal }.groupBy { LocalDate.parse(it.startLocal.take(10)).let { d -> d.minusDays(d.dayOfWeek.value - 1L) } }
        val weeks = (if (filter == "all" && current !in grouped) grouped + (current to emptyList()) else grouped).toList().sortedByDescending { it.first }
        weeks.forEach { (monday, runs) ->
            item(key = "w$monday") {
                val pal = LocalPal.current
                val km = Math.round(runs.filter { it.isRun }.sumOf { it.distance ?: 0.0 } / 1000)
                if (pal.neo) Text("${Fmt.week(monday).replace("Semaine", "Sem.").uppercase()} · $km KM", Modifier.padding(top = 10.dp).background(pal.band).padding(horizontal = 10.dp, vertical = 4.dp), color = pal.onBand, fontSize = 12.sp, fontWeight = FontWeight.Black)
                else Row(Modifier.fillMaxWidth().padding(top = 14.dp, start = 4.dp, end = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(Fmt.week(monday), color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("$km km", color = pal.muted, fontSize = 14.sp)
                }
            }
            if (runs.isEmpty()) item(key = "empty$monday") { Muted("Aucune séance cette semaine pour l'instant.", Modifier.padding(start = 4.dp), size = 14) }
            items(runs, key = { it.id }) { a ->
                val pal = LocalPal.current
                Card { ActivityLine(a, if (neoStyle) null else snap.analysis.effortOf(a), onOpen) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

/* ---------- Charge ---------- */

@Composable
private fun ZonePill(zone: String) {
    val pal = LocalPal.current
    val (label, color) = when (zone) {
        "fresh" -> "Frais" to pal.accent
        "optimal" -> "Optimal" to pal.good
        "high" -> "Élevée" to pal.warn
        else -> "Surcharge" to pal.bad
    }
    Text(label, Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 2.dp), color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Score(label: @Composable () -> Unit, value: Double?, max: Int, hint: String, extra: String? = null) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { label() }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value?.let { Fmt.num(it) } ?: "–", fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
            Text("/ $max", Modifier.padding(start = 4.dp, bottom = 4.dp), color = pal.muted)
            extra?.let { Text(it, Modifier.padding(start = 10.dp, bottom = 4.dp), color = pal.muted, fontSize = 14.sp) }
        }
        ProgressBar(((value ?: 0.0) / max).toFloat(), pal.accent, Modifier.padding(top = 6.dp).fillMaxWidth())
        Muted(hint, Modifier.padding(top = 4.dp))
    }
}

@Composable
fun LoadScreen(snap: Snapshot) {
    val pal = LocalPal.current
    val points = snap.analysis.load.takeLast(90)
    val today = snap.analysis.today
    var selected by remember { mutableStateOf<Int?>(null) }
    Page {
        Section("Charge globale", "Charge, récupération et fatigue sur les 3 derniers mois")
        if (today == null) {
            Card { Muted("Pas encore d'activité pour calculer la charge.", size = 14) }
            return@Page
        }
        val zone = today.fatigue?.let(Insights::zoneOf)
        val weekAgo = snap.analysis.load.getOrNull(snap.analysis.load.size - 8)
        val trend = weekAgo?.let { Math.round((today.week - it.week) * 10) / 10.0 }
        val global = remember(snap) { points.takeLast(28).map { snap.analysis.globalOn(it.date) } }
        val globalToday = snap.analysis.globalToday
        Card(title = "Charge globale") {
            Score({ Muted("Aujourd'hui", size = 14) }, globalToday, 20, "Ta charge des derniers jours comparée à ton habitude, alourdie quand ta récupération se dégrade.")
            Score(
                { Muted("Charge des 7 derniers jours", size = 14) }, today.week, 20, "${Math.round(today.weekKm)} km, ${Txt.plural(today.weekSessions, "séance")}",
                trend?.takeIf { it != 0.0 }?.let { "${if (it > 0) "↗ +" else "↘ −"}${Fmt.num(Math.abs(it))}" },
            )
            Score({ Muted("Fatigue", size = 14); zone?.let { ZonePill(it) } }, today.fatigue, 10, "Ta semaine comparée à ton mois (3 à 7 = équilibré)")
            Text(Insights.adviceOf(zone), Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.track).padding(12.dp), color = pal.text, fontSize = 14.sp, lineHeight = 20.sp)
        }
        val labels = points.indices.filter { it % 30 == 0 }.map { it to Fmt.dayMonth(LocalDate.parse(points[it].date)) }
        val labels28 = global.indices.filter { it % 7 == 0 }.map { it to Fmt.dayMonth(LocalDate.parse(points.takeLast(28)[it].date)) }
        fun readout(p: LoadPoint?, text: (LoadPoint) -> String) = if (p == null) null else "${Fmt.dayMonth(LocalDate.parse(p.date))} · ${text(p)}"
        val point = selected?.let { points.getOrNull(it) }
        var selected28 by remember { mutableStateOf<Int?>(null) }
        Card(title = "Charge globale, 28 derniers jours (sur 20)") {
            LineChart(listOf(Series(global, pal.violet, fill = true)), 0.0, 20.0, labels28, selected = selected28, readout = selected28?.let { i -> global.getOrNull(i)?.let { v -> "${Fmt.dayMonth(LocalDate.parse(points.takeLast(28)[i].date))} · ${Fmt.num(v)} / 20" } }, onSelect = { selected28 = it })
        }
        Card(title = "Fatigue (sur 10)") {
            LineChart(listOf(Series(points.map { it.fatigue }, pal.warn)), 0.0, 10.0, labels, selected = selected, readout = readout(point) { p -> p.fatigue?.let { "${Fmt.num(it)} / 10" } ?: "pas assez d'historique" }, onSelect = { selected = it })
        }
        Card(title = "Comment lire ces chiffres") {
            listOf(
                "Charge globale (sur 20) : ta charge des 7 derniers jours (fréquence cardiaque et kilomètres courus) comparée à ce que tu encaisses d'habitude sur 6 semaines. Si tu charges plus que d'habitude et que ta récupération se dégrade (VFC, FC de repos, sommeil sur 7 nuits), elle monte davantage. Une bonne récupération ne la fait jamais descendre. Tout est calculé par l'appli, rien ne vient de la charge de Garmin.",
                "Charge des 7 derniers jours (sur 20) : la somme des efforts de toutes tes séances sur la période, footings compris. 20 correspond à tes semaines les plus chargées depuis le début de l'historique.",
                "Fatigue (sur 10) : ta semaine comparée à la semaine moyenne de ton mois. Sous 3, tu es frais ; de 3 à 7, la charge est équilibrée ; au-delà de 8,5, c'est la surcharge.",
            ).forEach { Text(it, Modifier.padding(vertical = 5.dp), color = pal.muted, fontSize = 14.sp, lineHeight = 20.sp) }
        }
    }
}

@Composable
fun Legend(label: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 16.dp, height = 10.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Muted(label, Modifier.padding(start = 6.dp))
    }
}
