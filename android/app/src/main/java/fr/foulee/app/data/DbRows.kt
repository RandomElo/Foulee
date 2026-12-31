package fr.foulee.app.data

import fr.foulee.app.domain.Categories
import fr.foulee.app.sync.StravaActivity

class ActivityRow(
    val id: Long,
    val startLocal: String, // "2026-10-24 07:30:12"
    val type: String,
    val distance: Double?, // m
    val duration: Double?, // s
    val averageSpeed: Double?, // m/s
    val averageHr: Double?,
    val maxHr: Double?,
    val trainingLoad: Double?,
    val name: String,
    val elevation: Double?, // m
    val hrZones: List<Double>? = null, // seconds in zones 1..5
    val aerobicTe: Double? = null,
    val anaerobicTe: Double? = null,
    val teLabel: String? = null,
    val cadence: Double? = null,
    val strideLength: Double? = null, // cm
    /** Detected from the laps, e.g. "3 × 1000 m (r : 2 min 30)". Computed locally, never sent by the activity list. */
    val intervalTitle: String? = null,
    /** Kind of session chosen by hand: always wins over the detection */
    val manualCategory: String? = null,
    /** Heart-rate TRIMP from the curve, when the curve is stored */
    val trimp: Double? = null,
    /** Lowest temperature read by the watch, °C */
    val minTemperature: Double? = null,
    /** VO2 max estimated by the watch for this activity */
    val vo2Max: Double? = null,
    /** What Strava says about the same outing (name, description, labels), when the home server gave it and it matched */
    val strava: StravaActivity? = null,
    /** Timed (false) or measured (true) recoveries chosen by hand, by label of the efforts ("200 m"). Empty: the rule decides. */
    val recoveryModes: Map<String, Boolean> = emptyMap(),
    /** Race pace the reps were run at, chosen by hand or accepted from the proposal: "5 km", "10 km", "semi", "marathon", or "none" (refused). Null: not decided. */
    val speciality: String? = null,
    /** kcal as Garmin counts them */
    val calories: Double? = null
) {
    val isRun get() = type.contains("running")
    val category: String get() = Categories.of(this)
    val title: String get() = intervalTitle ?: name
}

class Sample(val d: Double?, val t: Double?, val hr: Double?, val speed: Double?, val ele: Double?)

class Lap(
    val distance: Double?,
    val duration: Double?,
    val averageSpeed: Double?,
    val averageHr: Double?,
    val maxHr: Double?,
    val elevationGain: Double?,
    val intensityType: String?,
    val stepIndex: Int?
)

/** Heart-rate / pace / altitude curves (about 600 points), the GPS track and the watch laps of one activity. */
class ActivityDetail(val samples: List<Sample>, val track: List<Pair<Double, Double>>, val laps: List<Lap>)

class RunRecord(val startedAt: Long, val finishedAt: Long, val mode: String, val trigger: String, val status: String, val error: String?, val newActivities: Int, val days: Int)

class DailyRow(
    val date: String,
    val restingHr: Double?,
    val avgStress: Double?,
    val bodyBatteryHigh: Double?,
    val sleepSeconds: Double?,
    val sleepScore: Double?,
    val hrvNight: Double?,
    val steps: Double? = null,
    val bodyBatteryLow: Double? = null,
    val deepSleep: Double? = null,
    val lightSleep: Double? = null,
    val remSleep: Double? = null,
    val awakeSleep: Double? = null
)

/** What Garmin says about the form: VO2 max, training status, acute / chronic load, load balance, race predictions. */
class FitnessRow(
    val date: String,
    val vo2Max: Double?,
    val status: String?,
    val acuteLoad: Double?,
    val chronicLoad: Double?,
    val chronicMin: Double?,
    val chronicMax: Double?,
    val acwr: Double?,
    val acwrStatus: String?,
    val loadAerobicLow: Double?,
    val loadAerobicHigh: Double?,
    val loadAnaerobic: Double?,
    val loadBalance: String?,
    val race5k: Double?,
    val race10k: Double?,
    val raceHalf: Double?,
    val raceMarathon: Double?
)

class CheckRow(val at: Long, val source: String, val result: String, val newRuns: Int, val ms: Long)

/** [delayMinutes]: from the end of the session to the moment the app saw it on Garmin. */
class DetectionRow(val activityId: Long, val endedAt: Long, val detectedAt: Long, val source: String) {
    val delayMinutes get() = (detectedAt - endedAt) / 60_000.0
}
