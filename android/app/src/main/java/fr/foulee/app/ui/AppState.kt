package fr.foulee.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.foulee.app.Detection
import fr.foulee.app.data.ActivityRow
import fr.foulee.app.data.DailyRow
import fr.foulee.app.data.Db
import fr.foulee.app.data.FitnessRow
import fr.foulee.app.data.RunRecord
import fr.foulee.app.data.Settings
import fr.foulee.app.domain.Analysis
import fr.foulee.app.domain.Energy
import fr.foulee.app.domain.Insights
import fr.foulee.app.domain.Intervals
import fr.foulee.app.domain.LoadCompare
import fr.foulee.app.domain.LoadComparison
import fr.foulee.app.domain.SessionHistory
import fr.foulee.app.domain.UserRefs
import fr.foulee.app.sync.GarminAuth
import fr.foulee.app.sync.RunChecker
import fr.foulee.app.sync.StravaSync
import fr.foulee.app.sync.Sync
import fr.foulee.app.sync.SyncEngine
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class Week(val start: LocalDate, val distance: Double, val duration: Double, val elevation: Double, val count: Int)

/** Everything the screens show, computed once per reload. */
class Snapshot(
    val activities: List<ActivityRow>,
    val daily: List<DailyRow>,
    val analysis: Analysis,
    val weeks: List<Week>,
    val weekKm: Double,
    val lastWeekKm: Double,
    val weekRuns: Int,
    val runs: List<RunRecord>,
    val garminTotal: Int,
    /** Interval sessions with their history, for the analysis (computed on first use) */
    val history: SessionHistory,
    val compare: LoadComparison,
    val fitness: List<FitnessRow>,
    /** Strava outings with no Garmin match (weight training…): shown in the lists only, never in the load, the profile or the detection */
    val stravaOnly: List<ActivityRow> = emptyList()
)

/** Raise it when the interval detection changes: the titles stored in the base are rebuilt from the stored laps. */
private const val TITLES_VERSION = 30

class AppState(private val context: Context) : ViewModel() {
    private val settings = Settings(context)
    val auth = GarminAuth(context)
    fun chooseStyle(style: String) {
        if (style == "revue" && settings.style != "revue") settings.mode = "auto"
        settings.style = style
        db.addLog("I", "reglage", "style : $style")
    }
    fun chooseMode(mode: String) {
        settings.mode = mode
        db.addLog("I", "reglage", "mode : $mode")
    }
    fun saveRefs(vma: Double, r5: Double, r10: Double, rHalf: Double, hrMax: Int, hrRest: Int) {
        settings.saveRefs(vma, r5, r10, rHalf, hrMax, hrRest)
        db.addLog("I", "reglage", "références : VMA $vma, 5 km ${UserRefs.formatTime(r5)}, 10 km ${UserRefs.formatTime(r10)}, semi ${UserRefs.formatTime(rHalf)}, FC max ${if (hrMax > 0) hrMax else "auto"}, FC repos ${if (hrRest > 0) hrRest else "auto"}")
        reload()
    }
    val lastSyncAt get() = settings.lastSuccessAt
    fun recoveryAlertDue() = settings.recoveryAlertDay != LocalDate.now().toString()
    fun recoveryAlerted() {
        settings.recoveryAlertDay = LocalDate.now().toString()
    }
    val db = Db(context)

    /** Work off the main thread, cancelled with the app state. */
    private fun io(block: () -> Unit): Job = viewModelScope.launch(Dispatchers.IO) { block() }

    val strava = StravaState(context, settings, db, { io(it) }, { snapshot }, { reload() }, ::build)

    val traces = TracesState(context, db, auth) { io(it) }

    var loggedIn by mutableStateOf(settings.loggedIn)

    val backup = BackupState(context, db, { io(it) }, ::applyRestored)

    /** What a restore wrote takes effect at once. */
    private fun applyRestored() {
        // A new Settings reads the references and the look again
        val fresh = Settings(context)
        strava.reloadSettings()
        traces.reloadSettings()
        autoCheck = fresh.autoCheck
        firstName = fresh.firstName
        photo = fresh.photoUrl
        loggedIn = fresh.loggedIn
        if (loggedIn && autoCheck) Detection.schedule(context) else Detection.cancel(context)
        reload()
    }

    /** The introduction is for someone who opens the app for the first time: whoever is already signed in never sees it. */
    var onboardingDone by mutableStateOf(settings.onboardingDone || settings.loggedIn)
    fun finishOnboarding() {
        settings.onboardingDone = true
        onboardingDone = true
    }
    var snapshot by mutableStateOf<Snapshot?>(null)

    /** Set once the outings of the Strava server are on the phone: the year in review opens. */
    var reviewReady by mutableStateOf(false)

    /** Login, reset and other actions that are not a sync (a sync is in [SyncEngine.current]) */
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var needsMfa by mutableStateOf(false)
    var firstName by mutableStateOf(settings.firstName)
    var photo by mutableStateOf(settings.photoUrl)
    var autoCheck by mutableStateOf(settings.autoCheck)

    val syncing get() = SyncEngine.current != null

    /** The race pace of the reps of one session: "5 km", "10 km", "semi", "marathon" or "none". The text follows at once. */
    fun setSpeciality(id: Long, speciality: String?) = io {
        db.setSpeciality(id, speciality)
        reload()
    }

    // Reads of the local base for the screens, which do not open it themselves
    fun storedDetail(id: Long) = db.detail(id)
    fun fetchDetail(id: Long) = Sync.detail(auth, db, id)
    fun storedTrack(id: Long) = db.track(id)
    fun storedSamples(id: Long) = db.samples(id)
    fun lapsOf(id: Long) = db.lapsOf(listOf(id))[id]
    fun logsAbout(id: Long) = db.logsMatching(id.toString())
    fun logs(limit: Int, onlyProblems: Boolean) = db.logs(limit, onlyProblems)
    fun stravaSent() = db.stravaSent()
    fun refs() = Insights.refs(db)
    val weightKg get() = settings.weightKg ?: Energy.DEFAULT_WEIGHT_KG

    fun detections(limit: Int) = db.detections(limit)
    fun checks(limit: Int) = db.checks(limit)
    fun checkCountSince(since: Long) = db.checkCountSince(since)

    /** On app start: fill the screens from the local base, then bring it up to date. */
    fun start() {
        strava.refreshStravaProblem()
        if (!loggedIn) return
        reload()
        // New columns (zones, laps, kinds…): fetch the lists again once after an update
        sync(if (settings.initialized && !db.isEmpty() && settings.dataVersion >= SyncEngine.DATA_VERSION) "today" else "full")
    }

    private val reloadSeq = java.util.concurrent.atomic.AtomicInteger()

    /** Rebuilds the screens from the base. Only the latest call may publish: an older one that finishes late would put stale data back on the home page. */
    private fun publish(mine: Int) {
        val built = build(db.activities().sortedByDescending { it.startLocal })
        synchronized(this) { if (mine == reloadSeq.get()) snapshot = built }
    }

    /** Comes back to the app: shows what a background sync or check wrote meanwhile. */
    fun refresh() {
        val mine = reloadSeq.incrementAndGet()
        io { publish(mine) }
    }

    fun reload(): Job = io {
        val mine = reloadSeq.incrementAndGet()
        refreshTitles()
        publish(mine)
        strava.pushTexts()
        snapshot?.takeIf { settings.diagnostic }?.let { runCatching { logDiagnostic(it) } }
    }

    /** One line per interval session (score and its parts) and per day (global load and its parts), in the journal under "diag". */
    private fun logDiagnostic(snap: Snapshot) {
        // Computed first: the transaction only covers the writing, a sync may be writing at the same time
        val lines = ArrayList<String>()
        val sessions = snap.activities.filter { it.intervalTitle != null }.sortedByDescending { it.startLocal }.take(60)
        val laps = db.lapsOf(sessions.map { it.id })
        for (a in sessions) {
            val an = laps[a.id]?.let { snap.history.analyze(a.id, emptyList(), it) } ?: continue
            lines.add("note ${a.startLocal.take(10)} ${a.intervalTitle?.take(50)} : ${an.score} (intensité ${an.scoreIntensity} [FC ${an.intensityHrPct} % réserve, allure ${an.intensityPaceRatio} % du max], volume ${an.scoreVolume} [${an.effortMinutes?.let { Insights.dec(it, 0) }} min], niveau ${an.scoreLevel}, régularité ${an.scoreRegularity}, écart ${an.paceVariationPct} %, fin ${an.fadePct?.let { Insights.dec(it) }} %, écart d'allure vs habitude ${an.paceIndex} %, verdict ${an.verdict})")
        }
        for (p in snap.analysis.load.takeLast(60)) {
            val g = snap.analysis.globalPartsOn(p.date) ?: continue
            lines.add("charge ${p.date} : ${g.total} (cœur ×${Insights.dec(g.trainingRatio, 2)}, km ${g.volumeRatio?.let { "×" + Insights.dec(it, 2) } ?: "n/d"}, déficit ${Insights.dec(g.deficit, 2)} ${g.unfavorable.joinToString("/") { it.first }}, nuit ${if (g.hasNight) "oui" else "non"})")
        }
        lines.add("référence de semaine (20/20) : ${Insights.dec(snap.analysis.weekRef, 0)} points de charge")
        db.inTransaction { lines.forEach { db.addLog("I", "diag", it) } }
    }

    private fun refreshTitles() {
        if (settings.titlesVersion >= TITLES_VERSION) return
        // Version 12 cut an effort too short on one session: its laps are fetched again from Garmin by the next sync
        if (settings.titlesVersion == 12) {
            val split = db.lapsOf(db.detailIds()).filterValues { laps -> laps.any { it.stepIndex == Intervals.APP_SPLIT } }.keys
            db.inTransaction { split.forEach { db.deleteDetail(it) } }
        }
        // Sessions already on the phone: cut the efforts the watch did not split, once
        // (computed outside the transactions, written by small batches: a sync may be writing at the same time)
        for (batch in db.detailIds().chunked(20)) {
            val repaired = batch.mapNotNull { id -> db.detail(id)?.let { d -> Intervals.repairLaps(d.laps, d.samples) }?.let { id to it } }
            db.inTransaction { repaired.forEach { (id, laps) -> db.saveLaps(id, laps) } }
        }
        // Every session with laps, and those only Strava describes (treadmill, no laps)
        db.refreshTitles(db.lapIds() + db.stravaTitleSources().keys)
        settings.titlesVersion = TITLES_VERSION
    }

    private fun build(activities: List<ActivityRow>): Snapshot {
        val today = LocalDate.now()
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        val runs = activities.filter { it.isRun }
        fun between(from: LocalDate, to: LocalDate) = runs.filter { it.startLocal.take(10) >= from.toString() && it.startLocal.take(10) <= to.toString() }
        val weeks = (25 downTo 0).map { i ->
            val start = monday.minusWeeks(i.toLong())
            val list = between(start, start.plusDays(6))
            Week(start, list.sumOf { it.distance ?: 0.0 }, list.sumOf { it.duration ?: 0.0 }, list.sumOf { it.elevation ?: 0.0 }, list.size)
        }
        // Read once: the analysis, the history and the screens share these lists
        val oldestFirst = activities.sortedBy { it.startLocal }
        val daily = db.dailyRows()
        val analysis = Insights.analyze(oldestFirst, daily)
        return Snapshot(
            activities, daily, analysis, weeks, weeks.last().distance / 1000, weeks[weeks.size - 2].distance / 1000, weeks.last().count,
            db.runs(), settings.garminTotal, SessionHistory(oldestFirst, db, analysis), LoadCompare.compute(activities, analysis), db.fitnessRows(),
            db.stravaOnlyRows()
        )
    }

    /** Kind of session chosen by hand (null: back to the automatic detection). Lists, filters and load use it at once. */
    fun setCategory(id: Long, category: String?) = io {
        db.setManualCategory(id, category)
        reload()
    }

    /** Timed or measured recoveries for one type of efforts, chosen by hand (null: back to the automatic rule). The title follows at once. */
    fun setRecoveryMode(id: Long, key: String, measured: Boolean?) = io {
        db.setRecoveryMode(id, key, measured)
        db.refreshTitle(id)
        reload()
    }

    /** "today": latest data. "full": whole history and the whole wellness window. */
    fun sync(mode: String, trigger: String = "manual") {
        if (syncing) return
        io {
            val status = SyncEngine.run(context, mode, trigger)
            strava.refreshStravaProblem()
            if (strava.stravaConfigured && strava.stravaProblem.isEmpty()) {
                strava.stravaMessage = ""
                strava.checkMessage = ""
                strava.textStatus = ""
            }
            // The runs already on Garmin at the first sync do not notify
            if (status != null && status != "error" && !settings.initialized) RunChecker.markAllSeen(context)
            if (settings.firstName == null) runCatching { auth.refreshProfile() }
            firstName = settings.firstName
            photo = settings.photoUrl
            reload()
        }
    }

    fun login(email: String, password: String) = action("Connexion à Garmin…") {
        when (val result = auth.login(email, password)) {
            is GarminAuth.Login.NeedsMfa -> {
                needsMfa = true
                message = "Garmin demande un code (${result.method}). Saisis-le puis valide."
            }
            GarminAuth.Login.Done -> afterLogin()
        }
    }

    fun verifyMfa(code: String) = action("Vérification du code…") {
        auth.verifyMfa(code)
        needsMfa = false
        afterLogin()
    }

    private fun afterLogin() {
        loggedIn = true
        message = ""
        if (settings.autoCheck) Detection.schedule(context)
        sync("full", "login")
    }

    fun toggleAutoCheck(on: Boolean) {
        settings.autoCheck = on
        autoCheck = on
        if (on) Detection.schedule(context) else Detection.cancel(context)
    }

    fun test() = action("Envoi de la notification de test…") {
        val run = RunChecker.notifyLatest(context)
        message = if (run == null) "Aucune course en local." else "Notification envoyée : ${run.summary}"
    }

    /** Empties the local copy and fetches everything again. The Garmin login is kept. */
    fun reset() {
        if (syncing) return
        traces.clear()
        db.clear()
        RewindCache(context).clear()
        settings.seenIds = emptySet()
        settings.initialized = false
        settings.stravaCursor = null
        snapshot = null
        reload()
        sync("full")
    }

    fun logout() {
        Detection.cancel(context)
        traces.clear()
        db.clear()
        RewindCache(context).clear()
        settings.clear()
        loggedIn = false
        snapshot = null
        firstName = null
        photo = null
        message = ""
    }

    /** The year in review without a Garmin account: the outings come from the home Strava server. */
    fun stravaReview(url: String, key: String) {
        strava.saveStrava(url, key)
        action("Lecture des sorties Strava…") {
            // Server out of reach: the outings already on the phone still make a story
            val result = runCatching { StravaSync.run(settings, db) }.onFailure { if (db.stravaCount() == 0) throw it }
            showLocal()
            message = result.getOrNull()?.warning.orEmpty()
            reviewReady = true
        }
    }

    /** Builds the screens from what the phone holds. */
    fun showLocal() = publish(reloadSeq.incrementAndGet())

    private fun action(label: String, block: () -> Unit) {
        if (busy) return
        busy = true
        message = label
        io {
            try {
                block()
            } catch (e: Exception) {
                db.addLog("E", "action", "$label : ${e.javaClass.simpleName}: ${e.message}")
                message = "Erreur : ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }
}
