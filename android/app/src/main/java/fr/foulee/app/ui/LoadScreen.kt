package fr.foulee.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.Insights
import fr.foulee.app.domain.LoadPoint
import fr.foulee.app.domain.Txt
import java.time.LocalDate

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
                { Muted("Charge des 7 derniers jours", size = 14) },
                today.week,
                20,
                "${Math.round(today.weekKm)} km, ${Txt.plural(today.weekSessions, "séance")}",
                trend?.takeIf { it != 0.0 }?.let { "${if (it > 0) "↗ +" else "↘ −"}${Fmt.num(Math.abs(it))}" }
            )
            Score({
                Muted("Fatigue", size = 14)
                zone?.let { ZonePill(it) }
            }, today.fatigue, 10, "Ta semaine comparée à ton mois (3 à 7 = équilibré)")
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
                "Fatigue (sur 10) : ta semaine comparée à la semaine moyenne de ton mois. Sous 3, tu es frais ; de 3 à 7, la charge est équilibrée ; au-delà de 8,5, c'est la surcharge."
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
