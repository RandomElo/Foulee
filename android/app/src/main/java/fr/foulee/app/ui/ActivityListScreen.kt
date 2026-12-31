package fr.foulee.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.Categories
import fr.foulee.app.domain.Fmt
import java.time.LocalDate
import kotlinx.coroutines.flow.first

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
            contentAlignment = Alignment.Center
        ) {
            Icon(iconOf(a.type), null, Modifier.size(20.dp), tint = if (pal.neo) pal.ink else pal.accent)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(a.title, fontWeight = FontWeight.Medium, maxLines = 2, color = pal.text)
            Muted("${Categories.label(a.category)} · ${Fmt.date(a.startLocal)}" + if (a.id < 0) " · Strava seulement" else "")
        }
        Column(horizontalAlignment = Alignment.End) {
            // A Strava-only outing without distance (weight training) shows its duration alone, not "0 km" and "n/d"
            if (a.id < 0 && (a.distance ?: 0.0) <= 0) {
                Text(Fmt.clock(a.duration), fontWeight = FontWeight.SemiBold, color = pal.text)
            } else {
                Text(Fmt.km(a.distance), fontWeight = FontWeight.SemiBold, color = pal.text)
                Muted("${Fmt.clock(a.duration)} · ${if (a.isRun) Fmt.pace(a.averageSpeed) else Fmt.speed(a.averageSpeed)}")
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = pal.neutral)
    }
}

@Composable
fun ActivitiesScreen(snap: Snapshot, onReview: () -> Unit, onExtra: (String) -> Unit, onOpen: (ActivityRow) -> Unit) {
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
                if (toReview > 0) {
                    Row(
                        Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(12.dp)).background(LocalPal.current.warn.copy(alpha = 0.14f)).clickable(onClick = onReview).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("À classer : $toReview course${if (toReview > 1) "s" else ""} ressemble${if (toReview > 1) "nt" else ""} à une compétition", color = LocalPal.current.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Shortcut(Icons.Filled.Map, "Carte des traces", Modifier.weight(1f)) { onExtra("carte") }
                    Shortcut(Icons.Filled.EmojiEvents, "Bilan de l'année", Modifier.weight(1f)) { onExtra("bilan") }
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
                if (pal.neo) {
                    Text("${Fmt.week(monday).replace("Semaine", "Sem.").uppercase()} · $km KM", Modifier.padding(top = 10.dp).background(pal.band).padding(horizontal = 10.dp, vertical = 4.dp), color = pal.onBand, fontSize = 12.sp, fontWeight = FontWeight.Black)
                } else {
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp, start = 4.dp, end = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(Fmt.week(monday), color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("$km km", color = pal.muted, fontSize = 14.sp)
                    }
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

/** A way into one of the full screens. */
@Composable
internal fun Shortcut(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.clip(shape).background(pal.card).border(if (pal.neo) 2.dp else 1.dp, pal.border, shape).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (pal.neo) pal.text else pal.accent)
        Text(label, Modifier.padding(start = 8.dp), color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/* ---------- Charge ---------- */

@Composable
internal fun ZonePill(zone: String) {
    val pal = LocalPal.current
    val (label, color) = when (zone) {
        "fresh" -> "Frais" to pal.accent
        "optimal" -> "Optimal" to pal.good
        "high" -> "Élevée" to pal.warn
        else -> "Surcharge" to pal.bad
    }
    Text(label, Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 2.dp), color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
}
