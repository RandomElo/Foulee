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
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import fr.foulee.app.data.Db
import fr.foulee.app.domain.Categories
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.IntervalAnalysis
import fr.foulee.app.domain.Intervals
import fr.foulee.app.domain.StravaText
import fr.foulee.app.domain.StravaTextBuilder
import fr.foulee.app.sync.StravaSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CategoryPicker(state: AppState, a: ActivityRow) {
    val pal = LocalPal.current
    var open by remember { mutableStateOf(false) }
    val manual = a.manualCategory != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        Muted("Type", size = 14)
        Box(Modifier.padding(start = 10.dp)) {
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).background(pal.card).clickable { open = true }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (manual) Categories.label(a.category) else "Automatique (${Categories.label(a.category)})", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = pal.text)
                Icon(Icons.Filled.ExpandMore, null, Modifier.padding(start = 4.dp).size(16.dp), tint = pal.muted)
            }
            DropdownMenu(open, { open = false }) {
                DropdownMenuItem({ Text("Automatique") }, {
                    open = false
                    state.setCategory(a.id, null)
                })
                Categories.all.forEach { c ->
                    DropdownMenuItem({ Text(Categories.label(c)) }, {
                        open = false
                        state.setCategory(a.id, c)
                    })
                }
            }
        }
        if (manual) Muted("choisi à la main", Modifier.padding(start = 8.dp))
    }
}

/** The actions on the text of a session, in one compact row: copy (a menu), spé and recoveries (dialogs), send. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextActions(state: AppState, a: ActivityRow, analysis: IntervalAnalysis?, text: StravaText) {
    val pal = LocalPal.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copyMenu by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var speOpen by remember { mutableStateOf(false) }
    var recOpen by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1500)
            copied = false
        }
    }
    fun copy(value: String) {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(value))
        copied = true
    }
    val small = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            OutlinedButton({ copyMenu = true }, Modifier.height(36.dp), contentPadding = small) { Text(if (copied) "Copié" else "Copier", fontSize = 13.sp) }
            DropdownMenu(copyMenu, { copyMenu = false }) {
                DropdownMenuItem({ Text("Le titre") }, {
                    copyMenu = false
                    copy(text.name)
                })
                DropdownMenuItem({ Text("La description") }, {
                    copyMenu = false
                    copy(text.description)
                })
                DropdownMenuItem({ Text("Titre et description") }, {
                    copyMenu = false
                    copy(text.name + "\n\n" + text.description)
                })
            }
        }
        if (analysis != null) {
            OutlinedButton({ speOpen = true }, Modifier.height(36.dp), contentPadding = small) {
                Text(a.speciality?.takeIf { it != "none" }?.let { "Spé : $it" } ?: "Spé", fontSize = 13.sp)
            }
        }
        if (analysis != null && analysis.groups.any { it.recovery != null }) OutlinedButton({ recOpen = true }, Modifier.height(36.dp), contentPadding = small) { Text("Récups", fontSize = 13.sp) }
        if (a.strava != null && state.strava.stravaConfigured) OutlinedButton({ state.strava.sendText(a) }, Modifier.height(36.dp), contentPadding = small) { Text("Envoyer", fontSize = 13.sp) }
    }
    if (state.strava.stravaConfigured && state.strava.textStatus.isNotEmpty()) Muted(state.strava.textStatus, Modifier.padding(top = 6.dp), size = 12)
    if (analysis != null && speOpen) SpecialityDialog(state, a, StravaTextBuilder.proposedSpeciality(analysis)) { speOpen = false }
    if (analysis != null && recOpen) RecoveryDialog(state, a, analysis) { recOpen = false }
}

/** The race pace of the reps ("Spé 5 km"): proposed from the pace, set only when Eloi taps one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpecialityDialog(state: AppState, a: ActivityRow, proposed: String?, onClose: () -> Unit) {
    val pal = LocalPal.current
    val current = a.speciality
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        containerColor = pal.card,
        titleContentColor = pal.text,
        textContentColor = pal.text,
        confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Fermer") } },
        title = { Text("Spé", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Muted(
                    if (proposed != null) "Tes répétitions longues sont à l'allure de ta course sur $proposed." else "Aucune allure de course ne correspond à cette séance.",
                    size = 13
                )
                FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("none" to "Pas de spé", "5 km" to "Spé 5 km", "10 km" to "Spé 10 km", "semi" to "Spé semi", "marathon" to "Spé marathon").forEach { (value, label) ->
                        // Proposed ones carry a mark so the suggestion is visible without being applied
                        val text = if (value == proposed && current != value) "$label (proposé)" else label
                        Chip(text, (current ?: "none") == value) {
                            state.setSpeciality(a.id, value)
                            onClose()
                        }
                    }
                }
            }
        }
    )
}

/** Timed or measured recovery, one choice per type of efforts: the detection is a guess, this corrects it in two taps. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryDialog(state: AppState, a: ActivityRow, analysis: IntervalAnalysis, onClose: () -> Unit) {
    val pal = LocalPal.current
    val groups = analysis.groups.filter { it.recovery != null }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        containerColor = pal.card,
        titleContentColor = pal.text,
        textContentColor = pal.text,
        confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Fermer") } },
        title = { Text("Récups", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Muted("Mesurée au temps ou à la distance ? Le titre change tout de suite.", size = 13)
                groups.forEach { g ->
                    val fixed = a.recoveryModes[g.label]
                    Column(Modifier.padding(top = 14.dp)) {
                        Text("${if (g.reps.size > 1) "${g.reps.size} × " else ""}${g.label} : ${g.recovery!!.label}", color = pal.text, fontSize = 14.sp)
                        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("Temps", g.recovery.measured == false) { state.setRecoveryMode(a.id, g.label, false) }
                            Chip("Distance", g.recovery.measured == true) { state.setRecoveryMode(a.id, g.label, true) }
                            if (fixed != null) Chip("Auto", false) { state.setRecoveryMode(a.id, g.label, null) }
                        }
                    }
                }
            }
        }
    )
}

internal class InfoLine(val text: String, val tone: String = "info")

private fun toneColor(pal: Pal, tone: String) = when (tone) {
    "ok" -> pal.good
    "warn" -> pal.warn
    "bad" -> pal.bad
    else -> pal.accent
}

/** A small rounded status label, tinted by its tone (a flat color with a dark text in the neo looks). */
@Composable
internal fun InfoPill(text: String, tone: String) {
    val pal = LocalPal.current
    val color = toneColor(pal, tone)
    val shape = RoundedCornerShape(if (pal.neo) pal.radius else 50.dp)
    Text(
        text,
        Modifier.clip(shape).background(if (pal.neo) neoFill(pal, color) else color.copy(alpha = 0.15f)).then(if (pal.neo) Modifier.border(2.dp, pal.border, shape) else Modifier).padding(horizontal = 10.dp, vertical = 4.dp),
        color = if (pal.neo) pal.ink else color,
        fontSize = 12.sp,
        fontWeight = if (pal.neo) FontWeight.Black else FontWeight.Medium
    )
}

/**
 * The "i" of a session: a status pill per subject at the top (Strava, Garmin, corrections), then one card per subject with its lines, each with
 * a colored dot, and the lines of the journal that mention the session.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InfoDialog(state: AppState, a: ActivityRow, detail: ActivityDetail?, intervals: IntervalAnalysis?, textOf: () -> StravaText?, onClose: () -> Unit) {
    val pal = LocalPal.current
    val journal by produceState(emptyList<Db.LogRow>(), a.id) { value = withContext(Dispatchers.IO) { state.logsAbout(a.id) } }
    val sent = remember(a.id) { state.stravaSent()["t${a.id}"]?.first }
    val added = remember(a.id) { state.stravaSent()["f${a.id}"] != null }
    val text = remember(a.id, intervals) { textOf() }
    val hash = text?.let { (it.name + "\n" + it.description).hashCode().toString(16) }
    val strava = a.strava
    val waiting = a.id in state.strava.stravaWaitingIds
    val identical = strava != null && text != null && strava.description.replace("\r\n", "\n").trim() == text.description.trim() && strava.name.trim() == text.name.trim()

    val stravaLines = buildList {
        if (!state.strava.stravaConfigured) {
            add(InfoLine("Pas de serveur Strava configuré.", "info"))
        } else if (strava == null) {
            add(if (waiting) InfoLine("En attente : la sortie n'est pas encore sur Strava, l'appli regarde chaque minute.", "warn") else InfoLine("Pas encore reliée à une sortie Strava.", "warn"))
        } else {
            add(InfoLine("Reliée à « ${strava.name} ».", "ok"))
            add(if (strava.labels.isEmpty()) InfoLine("Aucun label sur Strava.", "info") else InfoLine("Label : ${strava.labels.joinToString(", ") { l -> StravaSync.labelFr(l) }}.", "info"))
            if (added) {
                add(InfoLine("Ta description est gardée, la charge est ajoutée dessous.", "ok"))
            } else if (text != null) {
                add(
                    when {
                        identical -> InfoLine("Texte relu sur le serveur : identique à celui de l'appli.", "ok")
                        sent == hash -> InfoLine("Texte envoyé, pas encore relu à jour sur ce téléphone.", "warn")
                        else -> InfoLine("Texte pas encore envoyé (ou modifié depuis l'envoi).", "warn")
                    }
                )
            }
        }
    }
    val garminLines = buildList {
        add(if (detail != null) InfoLine("Courbe, tracé et ${detail.laps.size} tours sont sur le téléphone.", "ok") else InfoLine("La courbe et les tours ne sont pas encore chargés.", "warn"))
        if (state.lastSyncAt > 0) add(InfoLine("Dernière synchro réussie : ${Fmt.relative(state.lastSyncAt)}.", "info"))
    }
    val fixLines = buildList {
        (detail?.let { Intervals.notes(it.laps, it.samples) } ?: emptyList()).forEach { add(InfoLine(it, "warn")) }
        a.manualCategory?.let { add(InfoLine("Type choisi à la main : ${Categories.label(it)}.", "info")) }
        a.recoveryModes.takeIf { it.isNotEmpty() }?.let { add(InfoLine("Récupérations choisies à la main : ${it.entries.joinToString(", ") { (k, v) -> "$k ${if (v) "en distance" else "au temps"}" }}.", "info")) }
        a.speciality?.takeIf { it != "none" }?.let { add(InfoLine("Spé choisie : $it.", "info")) }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Card(highlight = pal.neo) {
                    Text(if (pal.neo) "CETTE SÉANCE" else "Cette séance", fontSize = 20.sp, fontWeight = if (pal.neo) FontWeight.Black else FontWeight.SemiBold, color = LocalPal.current.text)
                    Muted(a.title, Modifier.padding(top = 2.dp), size = 13)
                    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        InfoPill(if (!state.strava.stravaConfigured) "Strava · désactivé" else if (strava == null) (if (waiting) "Strava · en attente" else "Strava · non reliée") else if (identical || text == null) "Strava · à jour" else "Strava · à envoyer", if (!state.strava.stravaConfigured) "info" else if (strava == null) "warn" else if (identical || text == null) "ok" else "warn")
                        InfoPill(if (detail != null) "Garmin · complet" else "Garmin · incomplet", if (detail != null) "ok" else "warn")
                        InfoPill(if (fixLines.isEmpty()) "Aucune correction" else "${fixLines.size} correction${if (fixLines.size > 1) "s" else ""}", if (fixLines.isEmpty()) "info" else "warn")
                    }
                }
                listOf("Strava" to stravaLines, "Garmin" to garminLines, "Corrigé par l'appli ou par toi" to fixLines.ifEmpty { listOf(InfoLine("Rien à signaler.", "ok")) }).forEach { (title, lines) ->
                    Card(title = title) {
                        lines.forEachIndexed { i, l ->
                            Row(Modifier.fillMaxWidth().padding(top = if (i > 0) 8.dp else 0.dp), verticalAlignment = Alignment.Top) {
                                Box(Modifier.padding(top = 6.dp).size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(toneColor(LocalPal.current, l.tone)))
                                Text(l.text, Modifier.padding(start = 10.dp), color = LocalPal.current.text, fontSize = 14.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
                Card(title = "Journal") {
                    if (journal.isEmpty()) {
                        Muted("Aucune ligne pour cette séance.", size = 13)
                    } else {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(LocalPal.current.track).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            journal.forEach {
                                Text("${Fmt.dateTime(it.at)}  ${it.tag}  ${it.msg}", color = if (it.level == "E") LocalPal.current.bad else if (it.level == "W") LocalPal.current.warn else LocalPal.current.muted, fontSize = 11.sp, lineHeight = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
            Button(onClose, Modifier.fillMaxWidth()) { Text(if (pal.neo) "FERMER" else "Fermer", fontWeight = if (pal.neo) FontWeight.Black else FontWeight.Medium) }
        }
    }
}
