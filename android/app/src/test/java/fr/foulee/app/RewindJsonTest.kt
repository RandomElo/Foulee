package fr.foulee.app

import fr.foulee.app.data.ActivityRow
import fr.foulee.app.domain.RewindJson
import fr.foulee.app.domain.YearReview
import fr.foulee.app.sync.Kudoer
import fr.foulee.app.sync.Shoe
import fr.foulee.app.sync.StravaActivity
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RewindJsonTest {
    private val contract = JSONObject(fixture("outils/rewind/contrat.json"))
    private val types = contract.getJSONObject("types")
    private val today = LocalDate.of(2026, 12, 31)
    private var next = 1L

    private fun keys(o: JSONObject) = o.keys().asSequence().toSet()

    private fun respects(o: JSONObject) {
        val required = contract.getJSONArray("requis")
        for (i in 0 until required.length()) assertTrue(required.getString(i), o.has(required.getString(i)))
        for (key in keys(o)) {
            val value = o.get(key)
            val ok = when (types.optString(key)) {
                "string" -> value is String
                "int" -> value is Int || value is Long
                "bool" -> value is Boolean
                "array" -> value is JSONArray
                "object" -> value is JSONObject
                else -> false
            }
            assertTrue("$key = $value", ok)
        }
    }

    private fun loop(metres: Double) = (0..200).map {
        val a = 2 * PI * it / 200
        val r = metres / (2 * PI) / 111_195
        48.0 + r * sin(a) to 2.0 + r * (1 - cos(a)) * 1.5
    }

    private fun run(date: String, title: String? = null, kudos: Int = 0, partner: Boolean = false, type: String = "running"): ActivityRow {
        val id = next++
        val fans = listOf(Kudoer("1", "Camille D.", "https://exemple.invalid/1.png"), Kudoer("2", "Sacha M."), Kudoer("3", "Noa B.")).take(kudos)
        val strava = StravaActivity(
            "s$id", "Run", "Sortie <b>", "5 km RP 18:12", emptyList(), "$date 07:30:00", 3000.0, 3000.0, 10_000.0, 500.0, null,
            kudoers = fans, partners = if (partner) listOf(Kudoer("4", "Lou R.")) else null, shoe = Shoe("p", "Modèle A", 300.0)
        )
        return ActivityRow(
            id, "$date 07:30:00", type, 10_000.0, 3000.0, 3.33, 150.0, null, null, "Sortie", 500.0,
            hrZones = listOf(300.0, 1200.0, 900.0, 400.0, 200.0), intervalTitle = title, strava = strava
        )
    }

    private fun gym(date: String) = ActivityRow(next++, "$date 18:00:00", "strength_training", null, 3600.0, null, null, null, null, "Dos et pecs", null)

    @Test
    fun `a complete year writes the keys of the contract with the figures of the review`() {
        val list = listOf(run("2025-01-06"), run("2025-06-02")) +
            (2..9).map { run("2026-03-0$it", if (it < 5) "6 × 200 m" else null, kudos = 3, partner = true) } +
            listOf(
                gym("2026-03-10"), gym("2026-03-17"),
                run("2026-04-04", type = "running").let {
                    ActivityRow(next++, "2026-04-05 10:00:00", "running", 10_000.0, 2300.0, 4.3, null, null, null, "Course", null, manualCategory = "competition")
                }
            )
        val review = YearReview.of(list, 2026, today)!!
        val out = RewindJson.of(review, "Alex", List(5) { loop(5000.0) }, loop(5000.0), mapOf("https://exemple.invalid/1.png" to "data:image/jpeg;base64,AA=="))
        respects(out)
        assertEquals(emptySet<String>(), keys(contract.getJSONObject("complet")) - keys(out))
        assertEquals(review.count, out.getInt("activites"))
        assertEquals(Math.round(review.distance / 1000).toInt(), out.getInt("km"))
        assertEquals(review.persona.name, out.getJSONArray("profil").getString(0))
        assertEquals(review.favouriteSession!!.first, out.getJSONArray("seanceFetiche").getString(0))
        assertEquals("200 m", out.getJSONObject("repetition").getString("label"))
        assertEquals(1, out.getInt("competitions"))
        assertEquals(5, out.getJSONArray("traces").length())
        assertTrue(out.getJSONObject("topSortie").getJSONArray("trace").length() > 0)
        assertTrue(out.getJSONObject("photos").getJSONArray("fans").toString().contains("data:image"))
        // The shapes are normalised: no latitude of the tracks is left
        assertFalse(out.toString().contains("48.0"))
    }

    @Test
    fun `a bare year leaves out what it does not know`() {
        val list = (2..4).map { ActivityRow(next++, "2026-03-0$it 00:00:00", "yoga", null, null, null, null, null, null, "Séance", null) }
        val out = RewindJson.of(YearReview.of(list, 2026, today)!!, null, emptyList())
        respects(out)
        for (key in listOf("nom", "avant", "kcal", "creneau", "zones", "fractio", "competitions", "seanceFetiche", "repetition", "muscu", "kudos", "fans", "partenaires", "photos", "total", "chaussuresRecords")) {
            assertFalse(key, out.has(key))
        }
        assertFalse(out.toString().contains("null"))
        assertEquals(0, out.getJSONArray("traces").length())
    }
}
