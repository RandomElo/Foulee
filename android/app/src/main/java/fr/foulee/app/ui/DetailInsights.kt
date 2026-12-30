package fr.foulee.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.SessionAnalysis
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Percent (for the gauge, null when there is nothing to compare) and a short sentence. */
/** [detail]: why, for this session, in one line. [help]: how the part is calculated, shown behind its "i". */
internal class InsightPart(val label: String, val value: String, val fraction: Float, val tone: Int, val detail: String, val help: HelpSpec, val weight: Double? = null, val weightOf: String = "")

/** A scale drawn in a help window: where [marker] (0 to 1) sits between [ticks] (position, label), with its own value in [markerText]. */
internal class ScaleSpec(val label: String, val marker: Float, val markerText: String, val ticks: List<Pair<Float, String>>)

/** What the "i" of a part shows: one sentence, the scales with the place of this session on them, and a few short rules. */
internal class HelpSpec(val summary: String, val scales: List<ScaleSpec>, val bullets: List<String>)

internal class Insight(val percent: Int?, val gaugeLabel: String, val text: String, val parts: List<InsightPart> = emptyList(), val zoneValue: Double? = null)

internal fun insight(key: String, a: ActivityRow, snap: Snapshot, session: SessionAnalysis? = null): Insight? {
    val analysis = snap.analysis
    when (key) {
        "pace" -> {
            val speed = a.averageSpeed ?: return null
            val meters = a.distance ?: return null
            val since = LocalDate.now().minusDays(730).toString()
            val similar = snap.activities.filter {
                it.isRun && it.id != a.id && it.startLocal.take(10) >= since && it.averageSpeed != null && it.distance != null && abs(it.distance - meters) <= 0.2 * meters
            }
            val format = "${Fmt.num(meters / 1000, if (meters >= 20_000) 0 else 1)} km"
            if (similar.size < 3) return Insight(null, "", "Pas assez de sorties de $format environ pour comparer (il en faut au moins 3).")
            val speeds = similar.mapNotNull { it.averageSpeed }
            val pct = speeds.count { it < speed } * 100 / similar.size
            val mean = speeds.average()
            return Insight(pct, "plus rapide", "Plus rapide que $pct % de tes ${similar.size} sorties de $format environ sur 2 ans. Ta moyenne sur ce format : ${Fmt.pace(mean)}.")
        }
        "hr" -> {
            val hr = a.averageHr ?: return null
            val pct = (hr / analysis.refs.max * 100).roundToInt().coerceIn(0, 100)
            val zone = when {
                pct < 60 -> "zone 1, récupération"
                pct < 70 -> "zone 2, endurance"
                pct < 80 -> "zone 3, tempo"
                pct < 90 -> "zone 4, seuil"
                else -> "zone 5, effort maximal"
            }
            return Insight(pct, "de ta FC max", "${hr.roundToInt()} bpm de moyenne, soit $pct % de ta FC max estimée (${analysis.refs.max.roundToInt()} bpm) : $zone.")
        }
        "effort" -> {
            val effort = analysis.effortOf(a) ?: return null
            val label = when {
                effort < 3 -> "Séance facile"
                effort < 5 -> "Séance modérée"
                effort < 7 -> "Séance soutenue"
                else -> "Séance très dure"
            }
            val points = analysis.pointsOf(a)
            return Insight((effort * 10).roundToInt(), "d'effort", "$label." + (points?.let { " Elle pèse ${Fmt.num(it)} point${if (it >= 2) "s" else ""} sur les 20 de ta charge hebdomadaire." } ?: ""))
        }
        "week" -> {
            val p = snap.analysis.globalAfter(a) ?: return null
            fun times(v: Double) = "× ${Fmt.num(v, 2)}"
            val parts = buildList {
                add(
                    InsightPart(
                        "Charge d'entraînement",
                        times(p.trainingRatio),
                        (p.trainingRatio / 1.8).toFloat().coerceIn(0f, 1f),
                        0,
                        "tes 7 derniers jours contre tes 6 dernières semaines",
                        HelpSpec(
                            "La charge de ton cœur (fréquence cardiaque, tous sports) de ces derniers jours, comparée à ce que tu encaisses d'habitude.",
                            listOf(ScaleSpec("Ta charge, par rapport à ton habitude", (p.trainingRatio / 1.8).toFloat().coerceIn(0f, 1f), times(p.trainingRatio), listOf(0f to "0", (1 / 1.8).toFloat() to "× 1 = ton habitude", 1f to "× 1,8"))),
                            listOf("Les jours récents comptent plus que les anciens", "Un jour de repos baisse la valeur d'environ 11 %", "Comptée avec ta fréquence cardiaque, pas avec la charge de Garmin")
                        )
                    )
                )
                p.volumeRatio?.let {
                    add(
                        InsightPart(
                            "Volume couru",
                            times(it),
                            (it / 1.8).toFloat().coerceIn(0f, 1f),
                            1,
                            "${Math.round(p.weekKm)} km en ${p.weekSessions} séance${if (p.weekSessions > 1) "s" else ""} sur 7 jours",
                            HelpSpec(
                                "Les kilomètres de ces derniers jours comparés à tes kilomètres habituels. Ils voient le volume facile, que la fréquence cardiaque compte à peine.",
                                listOf(ScaleSpec("Tes kilomètres, par rapport à ton habitude", (it / 1.8).toFloat().coerceIn(0f, 1f), times(it), listOf(0f to "0", (1 / 1.8).toFloat() to "× 1 = ton habitude", 1f to "× 1,8"))),
                                listOf("Seule la course à pied compte", "Il pèse pour 40 % du rapport, le cœur pour 60 %")
                            )
                        )
                    )
                }
                val recoveryWord = if (!p.hasWatch) "montre non synchronisée" else if (p.deficit < 0.15) "comme d'habitude" else if (p.deficit < 0.5) "en baisse" else "en déficit"
                add(
                    InsightPart(
                        "Récupération",
                        recoveryWord,
                        p.deficit.toFloat(),
                        2,
                        if (p.unfavorable.isEmpty()) "VFC, FC de repos et sommeil sur 7 nuits" else p.unfavorable.joinToString(", ") { it.first } + " en dessous de ton habitude",
                        HelpSpec(
                            "Tes 7 dernières nuits (VFC, FC de repos, sommeil) comparées à tes deux mois d'avant.",
                            listOf(ScaleSpec("Ton déficit de récupération", p.deficit.toFloat(), recoveryWord, listOf(0f to "comme d'habitude", 1f to "déficit net"))),
                            listOf("Elle n'alourdit la charge que si tu charges plus que d'habitude et que ta récupération se dégrade", "Une bonne récupération ne fait jamais descendre la charge sous ce que dit l'entraînement seul", "Sans synchro de la montre, elle compte pour rien")
                        )
                    )
                )
            }
            val why = when {
                p.ratio >= 1.05 -> "Tu charges ${Math.round((p.ratio - 1) * 100)} % de plus que d'habitude."
                p.ratio <= 0.95 -> "Tu charges ${Math.round((1 - p.ratio) * 100)} % de moins que d'habitude."
                else -> "Tu charges comme d'habitude."
            } + if (p.deficit >= 0.15 && p.ratio > 1.0) " Ta récupération se dégrade, ce qui alourdit le chiffre." else ""
            return Insight((p.total / 20 * 100).roundToInt(), "de charge globale", why, parts, p.total)
        }
    }
    return null
}

internal fun percentile(sorted: List<Double>, p: Double) = sorted[(sorted.size * p).toInt().coerceIn(0, sorted.size - 1)]

/**
 * The pieces of a figure, drawn: a stacked bar of what each piece brings to the total (when the pieces have weights), then one gauge row per
 * piece with its weight in quotes (« 40 % de la note »), its value, an "i" that explains how it is calculated, and one line of why for this session.
 */
@Composable
internal fun InsightParts(parts: List<InsightPart>) {
    val pal = LocalPal.current
    val colors = listOf(pal.accent, pal.violet, pal.warn, pal.good)
    var help by remember { mutableStateOf<InsightPart?>(null) }
    help?.let { h -> HelpDialog(h) { help = null } }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val weighted = parts.mapNotNull { p -> p.weight?.let { p to it } }
        if (weighted.size > 1) {
            val total = weighted.sumOf { (p, weight) -> weight * p.fraction }
            if (total > 0) {
                Column {
                    Muted("Ce que chaque part apporte au total", size = 12)
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(18.dp).clip(RoundedCornerShape(if (pal.neo) 5.dp else 9.dp)).then(if (pal.neo) Modifier.border(2.dp, pal.border, RoundedCornerShape(5.dp)) else Modifier)) {
                        weighted.forEach { (p, weight) -> Box(Modifier.weight((weight * p.fraction / total).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(if (pal.neo) neoFill(pal, colors[p.tone % 4]) else colors[p.tone % 4])) }
                    }
                }
            }
        }
        parts.forEach { p ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors[p.tone % 4]))
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(p.label, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            p.weight?.let { Muted("« ${Math.round(it * 100)} % ${p.weightOf} »", size = 11) }
                        }
                    }
                    Text(p.value, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Box(Modifier.padding(start = 10.dp)) { SmallInfoButton { help = p } }
                }
                ProgressBar(p.fraction, colors[p.tone % 4], Modifier.fillMaxWidth().padding(top = 6.dp))
                Muted(p.detail, Modifier.padding(top = 4.dp), size = 12)
            }
        }
    }
}

/** The small "i" next to a figure: a round tinted button (a bordered square in the neo looks) that opens its explanation. */
@Composable
fun SmallInfoButton(onClick: () -> Unit) {
    val pal = LocalPal.current
    val shape = if (pal.neo) RoundedCornerShape(8.dp) else androidx.compose.foundation.shape.CircleShape
    Box(
        Modifier.size(26.dp).clip(shape).then(if (pal.neo) Modifier.background(pal.sky).border(2.dp, pal.border, shape) else Modifier.background(pal.accent.copy(alpha = 0.14f))).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text("i", color = if (pal.neo) pal.ink else pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Black, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic) }
}

/** The window of an "i": roomy, one sentence, then each scale with the place of this session on it, then the rules, one per line. */
@Composable
private fun HelpDialog(part: InsightPart, onClose: () -> Unit) {
    val pal = LocalPal.current
    val colors = listOf(pal.accent, pal.violet, pal.warn, pal.good)
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            Card(title = part.label) {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        part.weight?.let { InfoPill("« ${Math.round(it * 100)} % ${part.weightOf} »", "info") }
                        Text(part.help.summary, color = LocalPal.current.text, fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
                    }
                    part.help.scales.forEach { HelpScale(it, colors[part.tone % 4]) }
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        part.help.bullets.forEach { b ->
                            Row(verticalAlignment = Alignment.Top) {
                                Box(Modifier.padding(top = 7.dp).size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors[part.tone % 4]))
                                Text(b, Modifier.padding(start = 14.dp), color = LocalPal.current.text, fontSize = 15.sp, lineHeight = 22.sp)
                            }
                        }
                    }
                    Button(onClose, Modifier.fillMaxWidth().height(48.dp)) { Text(if (LocalPal.current.neo) "OK" else "Fermer", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

/** A bar from weak to strong with the ticks of the scale under it and a bubble, a stem and a knob where this session sits. */
@Composable
private fun HelpScale(scale: ScaleSpec, tone: androidx.compose.ui.graphics.Color) {
    val pal = LocalPal.current
    Column {
        Muted(scale.label, size = 13)
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val width = maxWidth
            val bubble = 74.dp
            val bubbleX = (width * scale.marker - bubble / 2).coerceIn(0.dp, width - bubble)
            Column {
                Box(Modifier.offset(x = bubbleX).width(bubble)) {
                    Text(scale.markerText, Modifier.fillMaxWidth().clip(RoundedCornerShape(if (pal.neo) pal.radius else 8.dp)).background(if (pal.neo) neoFill(pal, tone) else tone).then(if (pal.neo) Modifier.border(2.dp, pal.border, RoundedCornerShape(pal.radius)) else Modifier).padding(vertical = 5.dp), color = if (pal.neo) pal.ink else androidx.compose.ui.graphics.Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                }
                Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(22.dp)) {
                    Row(Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).then(if (pal.neo) Modifier.border(2.dp, pal.border, RoundedCornerShape(11.dp)) else Modifier)) {
                        Box(Modifier.weight(1f).fillMaxSize().background(pal.bad.copy(alpha = 0.35f)))
                        Box(Modifier.weight(1f).fillMaxSize().background(pal.warn.copy(alpha = 0.35f)))
                        Box(Modifier.weight(1f).fillMaxSize().background(pal.good.copy(alpha = 0.35f)))
                    }
                    Box(Modifier.offset(x = width * scale.marker - 3.dp).width(6.dp).fillMaxHeight().background(pal.text))
                }
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(34.dp)) {
                    scale.ticks.forEach { (f, label) ->
                        val w = 92.dp
                        val x = (width * f - w / 2).coerceIn(0.dp, width - w)
                        Text(label, Modifier.offset(x = x).width(w), color = pal.muted, fontSize = 11.sp, lineHeight = 14.sp, textAlign = if (f <= 0f) TextAlign.Start else if (f >= 1f) TextAlign.End else TextAlign.Center)
                    }
                }
            }
        }
    }
}
