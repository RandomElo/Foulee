package fr.foulee.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.foulee.app.StravaFollowUp
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.Db
import fr.foulee.app.data.Settings
import fr.foulee.app.domain.Fmt
import fr.foulee.app.domain.StravaTexts
import fr.foulee.app.domain.TextItem
import fr.foulee.app.sync.CheckItem
import fr.foulee.app.sync.CheckReport
import fr.foulee.app.sync.DiagLine
import fr.foulee.app.sync.DiagReport
import fr.foulee.app.sync.NetworkDiagnostic
import fr.foulee.app.sync.StravaCheck
import fr.foulee.app.sync.StravaSync

/**
 * Everything the app does with the home Strava server, and what the screens show of it. [snapshot], [reload] and [build] are those of the
 * app, [io] runs a block off the main thread, for as long as the app state lives.
 */
class StravaState(
    private val context: Context,
    private val settings: Settings,
    private val db: Db,
    private val io: (() -> Unit) -> Unit,
    private val latest: () -> Snapshot?,
    private val reload: () -> Unit,
    private val build: (List<ActivityRow>) -> Snapshot
) {
    private val snapshot: Snapshot? get() = latest()

    val stravaWaitingIds get() = settings.stravaWaiting.mapNotNull { it.substringBefore(":").toLongOrNull() }.toSet()

    /** The home Strava server (optional): address, whether a key is set, and the result of the last test. */
    var stravaUrl by mutableStateOf(settings.stravaUrl ?: "")
    var hasStravaKey by mutableStateOf(!settings.stravaKey.isNullOrBlank())
    var stravaMessage by mutableStateOf("")
    var stravaBusy by mutableStateOf(false)

    /** Keeps the address and the key (an empty key field keeps the one already stored). An empty address removes the key, which turns the server off, and brings back the default address. */
    fun saveStrava(url: String, key: String) {
        val address = StravaSync.normalize(url)
        // Another server has other ids and dates: start again from the beginning
        val changed = address != settings.stravaUrl
        if (changed) {
            settings.stravaCursor = null
            settings.stravaStatus = null
        }
        settings.stravaUrl = address
        stravaUrl = settings.stravaUrl.orEmpty()
        if (key.isNotBlank()) settings.stravaKey = key.trim()
        if (address == null) {
            settings.stravaKey = null
            settings.stravaCursor = null
        }
        hasStravaKey = !settings.stravaKey.isNullOrBlank()
        refreshStravaProblem()
        if (address == null) {
            stravaProblem = ""
            checkMessage = ""
            textStatus = ""
        }
        stravaMessage = if (address == null) "Serveur Strava retiré." else "Enregistré."
    }

    /** "Enregistrer": keeps the server, then reads every outing at once, so the year in review has them without anything else to do. */
    fun connectStrava(url: String, key: String) {
        saveStrava(url, key)
        if (!stravaConfigured || stravaBusy) return
        stravaBusy = true
        stravaMessage = "Enregistré. Lecture des sorties…"
        settings.stravaCursor = null
        io {
            stravaMessage = try {
                val result = StravaSync.run(settings, db)
                result.warning ?: "Enregistré, ${result.count} sorties lues."
            } catch (e: Exception) {
                "Enregistré, mais la lecture a échoué : ${e.message ?: e.javaClass.simpleName}"
            }
            stravaBusy = false
            reload()
        }
    }

    /** The Strava server is set up (address and key): everything that talks to it only shows then. */
    val stravaConfigured get() = stravaUrl.isNotBlank() && hasStravaKey

    /** After a restore wrote the address and the key. */
    fun reloadSettings() {
        stravaUrl = settings.stravaUrl.orEmpty()
        hasStravaKey = !settings.stravaKey.isNullOrBlank()
        stravaMessage = ""
        stravaLink = "unknown"
        refreshStravaProblem()
    }

    /** A Strava exchange went well: the errors left by earlier failures are no longer true, wherever they were shown. */
    private fun stravaWorked() {
        settings.stravaStatus = null
        stravaProblem = ""
        stravaMessage = ""
        checkMessage = ""
        textStatus = ""
    }

    /** The validation list of the labels: what is ticked, what kind was changed, what was refused. It outlives the dialog (a session can be opened and come back). */
    val reviewTicked = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    val reviewChosen = androidx.compose.runtime.mutableStateMapOf<String, String>()
    val reviewRefused = androidx.compose.runtime.mutableStateListOf<String>()

    /** Its scroll position, kept the same way: back from a session, the list is where it was. */
    var reviewList = androidx.compose.foundation.lazy.LazyListState()
        private set

    fun closeReview() {
        checkReport = null
        reviewTicked.clear()
        reviewChosen.clear()
        reviewRefused.clear()
        reviewList = androidx.compose.foundation.lazy.LazyListState()
    }

    /** The "Vérifier Strava" check: its answer (shown in a dialog), a message when there is nothing to show, and whether a call is running. */
    var checkReport by mutableStateOf<CheckReport?>(null)
    var checkMessage by mutableStateOf("")
    var checkBusy by mutableStateOf(false)

    /** Labels: a preview of what the server would change on every run (nothing is written), then Eloi validates what he wants. */
    fun checkStrava() {
        val snap = snapshot ?: return
        if (checkBusy) return
        checkBusy = true
        checkMessage = "Analyse en cours…"
        io {
            checkMessage = try {
                val items = StravaCheck.candidates(db, snap.activities, true)
                if (items.isEmpty()) {
                    "Rien à proposer : tout est déjà validé ou refusé."
                } else {
                    val report = StravaCheck.run(settings, db, items, apply = false)
                    stravaWorked()
                    reviewTicked.clear()
                    reviewChosen.clear()
                    reviewRefused.clear()
                    reviewList = androidx.compose.foundation.lazy.LazyListState()
                    checkReport = report
                    ""
                }
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            checkBusy = false
        }
    }

    /** "Refuser": this proposal is not shown again until the kind of the outing changes. */
    fun declineLabel(item: CheckItem) = io { db.markStravaSent(listOf(Triple(item.key, item.category, item.choice))) }

    /** Sends what was validated. [manual]: the kinds changed by hand (Garmin id to kind), kept in the app as well. */
    fun applyLabels(items: List<CheckItem>, manual: Map<Long, String>) {
        if (checkBusy || items.isEmpty()) return
        checkBusy = true
        checkMessage = "Envoi en cours…"
        io {
            checkMessage = try {
                manual.forEach { (id, category) -> db.setManualCategory(id, category) }
                val report = StravaCheck.run(settings, db, items, apply = true) { done, total -> checkMessage = "Envoi en cours : $done / $total" }
                stravaWorked()
                closeReview()
                val done = report.results.count { it.status in setOf("a-corriger", "planifie", "ecrit") }
                val problems = report.results.count { it.status !in setOf("a-corriger", "planifie", "ecrit", "inchange", "ignore", "conflit") }
                (
                    if (report.simulation) {
                        "Simulation : $done modification(s) prévue(s), rien n'a été écrit dans Strava (le serveur est en simulation)."
                    } else {
                        "$done modification(s) envoyée(s) à Strava."
                    }
                    ) + if (problems > 0) " $problems sortie(s) en erreur ou introuvable(s)." else ""
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            checkBusy = false
            reload()
        }
    }

    /** The network diagnostic for the Strava server: its report is shown in a dialog. */
    var diagReport by mutableStateOf<DiagReport?>(null)
    var diagBusy by mutableStateOf(false)

    fun diagnoseStrava(url: String) {
        if (diagBusy) return
        diagBusy = true
        io {
            diagReport = try {
                NetworkDiagnostic.run(context, url)
            } catch (e: Exception) {
                DiagReport(listOf(DiagLine(false, "Diagnostic", e.message ?: e.javaClass.simpleName)), "Le diagnostic n'a pas pu aller au bout.", false)
            }
            diagBusy = false
        }
    }

    /** State of the link with the server, for the small tile of the profile: "unknown", "checking", "ok", "session" (server up, Strava session lost) or "down". */
    var stravaLink by mutableStateOf("unknown")
    var stravaLinkDetail by mutableStateOf("")
    var stravaLinkAt by mutableStateOf(0L)
    var stravaEtat by mutableStateOf<StravaSync.Etat?>(null)

    /** A silent check of the saved address and key: only the tile changes. */
    fun pingStrava() {
        if (!stravaConfigured || stravaLink == "checking") return
        stravaLink = "checking"
        StravaSync.settingsLog = { db.addLog("W", "strava", it) }
        io {
            try {
                val answer = StravaSync.test(stravaUrl, settings.stravaKey)
                stravaEtat = StravaSync.etat(settings)
                stravaLink = if (answer.startsWith("Serveur joint")) "ok" else "session"
                stravaLinkDetail = answer
                if (stravaLink == "ok") stravaWorked()
            } catch (e: Exception) {
                stravaLink = "down"
                stravaLinkDetail = e.message ?: e.javaClass.simpleName
            }
            stravaLinkAt = System.currentTimeMillis()
            db.addLog(if (stravaLink == "ok") "I" else "W", "strava", "test du serveur : $stravaLink ($stravaLinkDetail)" + (stravaEtat?.let { " · v${it.version}, écriture ${if (it.writing) "active" else "en simulation"}, session ${it.session}" } ?: ""))
        }
    }

    fun testStrava(url: String, key: String) {
        if (stravaBusy) return
        stravaBusy = true
        stravaMessage = "Test en cours…"
        StravaSync.settingsLog = { db.addLog("W", "strava", it) }
        io {
            stravaMessage = try {
                StravaSync.test(url, key.ifBlank { settings.stravaKey }).also {
                    // The pill in the card header follows this test too, so the two never disagree
                    stravaLink = if (it.startsWith("Serveur joint")) "ok" else "session"
                    stravaLinkDetail = it
                    stravaLinkAt = System.currentTimeMillis()
                    if (stravaLink == "ok") stravaWorked()
                }
            } catch (e: Exception) {
                stravaLink = "down"
                stravaLinkDetail = e.message ?: e.javaClass.simpleName
                stravaLinkAt = System.currentTimeMillis()
                e.message ?: e.javaClass.simpleName
            }
            stravaBusy = false
        }
    }

    /** The problem of the last exchange with the server, if any, with its age: empty when all went well. */
    var stravaProblem by mutableStateOf("")

    fun refreshStravaProblem() {
        stravaProblem = settings.stravaStatus?.takeIf { it.isNotBlank() && settings.stravaKey != null }?.let { "$it (${Fmt.relative(settings.stravaStatusAt)})" } ?: ""
    }

    fun stravaSummary(): String? {
        val snap = snapshot ?: return null
        val matched = snap.activities.count { it.strava != null }
        val total = db.stravaCount()
        return if (total == 0) null else "$total activités Strava, $matched associées à Garmin."
    }

    /** What the last sending of titles and descriptions did, shown in the Strava card. */
    var textStatus by mutableStateOf("")
    private val pushing = java.util.concurrent.atomic.AtomicBoolean(false)

    /** New runs: their title and description go to the Strava server (only runs after the day the feature started). */
    fun pushTexts() {
        try {
            StravaTexts.push(settings, db)?.let {
                stravaWorked()
                textStatus = it
            }
        } catch (e: Exception) {
            db.addLog("E", "strava", "envoi des textes : ${e.javaClass.simpleName}: ${e.message}")
            textStatus = "Textes des nouvelles séances : " + (e.message ?: e.javaClass.simpleName)
        }
    }

    var easyTexts by mutableStateOf(settings.easyTexts)
    fun chooseEasyTexts(on: Boolean) {
        settings.easyTexts = on
        easyTexts = on
        db.addLog("I", "strava", "textes automatiques des footings : ${if (on) "activés" else "désactivés"}")
    }

    /** The text of the latest session already matched with its Strava outing, for the test of the modification. Null when there is none. */
    fun textTestCandidate(): TextItem? {
        val snap = snapshot ?: return null
        return snap.activities.filter { it.id > 0 && it.isRun && it.strava != null }.take(12).firstNotNullOfOrNull { StravaTexts.single(db, snap, it)?.takeUnless { item -> item.addition } }
    }

    /** "Envoyer à Strava" on one session, whatever its date. */
    fun sendText(a: ActivityRow) {
        if (!pushing.compareAndSet(false, true)) return
        textStatus = "Envoi en cours…"
        io {
            textStatus = try {
                StravaSync.settingsLog = { db.addLog("W", "strava", it) }
                // The outing may have appeared on Strava since the last sync: ask the server again before giving up
                val read = runCatching { StravaSync.run(settings, db) }
                val fresh = db.activity(a.id) ?: a
                val item = snapshot?.let { StravaTexts.single(db, it, fresh) }
                    ?: db.activity(a.id)?.let { row -> StravaTexts.single(db, build(db.activities().sortedByDescending { it.startLocal }), row) }
                if (item == null) {
                    if (fresh.strava == null) {
                        StravaFollowUp.start(context, listOf(a.id))
                        "Cette course n'est pas encore sur Strava : je réessaie chaque minute pendant 45 min et j'envoie le texte dès qu'elle y est."
                    } else {
                        "Rien à envoyer : pas de texte pour cette séance, ou tu as changé son titre ou sa description sur Strava."
                    }
                } else if (item.addition && read.isFailure) {
                    "Ta description n'a pas pu être relue sur le serveur : rien n'est envoyé."
                } else {
                    val outcome = StravaTexts.send(settings, db, listOf(item)).also { stravaWorked() }
                    StravaTexts.summary(outcome) + StravaTexts.verifySummary(StravaTexts.verify(settings, db, outcome))
                }
            } catch (e: Exception) {
                db.addLog("E", "strava", "envoi de ${a.id} : ${e.javaClass.simpleName}: ${e.message}")
                e.message ?: e.javaClass.simpleName
            } finally {
                pushing.set(false)
            }
        }
    }
}
