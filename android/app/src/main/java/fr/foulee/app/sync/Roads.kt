package fr.foulee.app.sync

import fr.foulee.app.domain.Way
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.floor
import org.json.JSONArray
import org.json.JSONObject

/**
 * Roads of OpenStreetMap, by square cells of a few kilometres, kept on the phone. Only the squares are asked for (to the Overpass API),
 * never a trace: the matching itself runs on the phone. The squares still tell roughly where the outings are.
 */
class Roads(private val folder: File, private val endpoint: String = ENDPOINT) {
    data class Cell(val row: Int, val col: Int) {
        val name get() = "${row}_$col"
    }

    fun cached(cell: Cell): Boolean = file(cell).let { it.exists() && System.currentTimeMillis() - it.lastModified() < MAX_AGE_MS }

    private fun file(cell: Cell) = File(folder, "${cell.name}.json")

    /** Downloads one cell. Throws when the server cannot be reached or keeps refusing. */
    fun fetch(cell: Cell) {
        folder.mkdirs()
        val south = cell.row * SIZE
        val west = cell.col * SIZE
        val box = String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f", south, west, south + SIZE, west + SIZE)
        val query = "[out:json][timeout:50];(way[\"highway\"][\"highway\"!~\"^(motorway|motorway_link|trunk|trunk_link|proposed|construction)$\"]" +
            "[\"footway\"!~\"^(sidewalk|crossing)$\"][\"service\"!=\"parking_aisle\"][\"area\"!=\"yes\"]($box);way[\"leisure\"=\"track\"]($box););out tags geom;"
        var wait = 5_000L
        repeat(ATTEMPTS) { attempt ->
            val connection = URL(endpoint).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("User-Agent", "Foulee-Android")
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write("data=${URLEncoder.encode(query, "UTF-8")}".toByteArray()) }
                val code = connection.responseCode
                if (code == 200) {
                    val json = JSONObject(connection.inputStream.bufferedReader().readText())
                    // Overpass answers 200 with a "remark" when it ran out of time: an incomplete cell must not be kept
                    if (json.has("remark")) throw IOException("réponse incomplète")
                    val temporary = File(folder, "${cell.name}.tmp")
                    temporary.writeText(compact(json).toString())
                    if (!temporary.renameTo(file(cell))) throw IOException("écriture impossible")
                    return
                }
                if (code != 429 && code != 504 || attempt == ATTEMPTS - 1) throw IOException("serveur des routes : HTTP $code")
            } finally {
                connection.disconnect()
            }
            Thread.sleep(wait)
            wait *= 2
        }
    }

    /** The ways of the cells already downloaded. */
    fun ways(cells: Collection<Cell>, keep: (Way) -> Boolean = { true }): List<Way> {
        val seen = HashSet<Long>()
        val out = ArrayList<Way>()
        for (cell in cells) {
            val file = file(cell)
            if (!file.exists()) continue
            val list = runCatching { JSONArray(file.readText()) }.getOrNull() ?: continue
            for (i in 0 until list.length()) {
                val w = list.getJSONArray(i)
                if (!seen.add(w.getLong(0))) continue
                val flat = w.getJSONArray(2)
                val way = Way(w.getLong(0), (0 until flat.length() step 2).map { flat.getDouble(it) to flat.getDouble(it + 1) }, w.getInt(1) == 1)
                if (keep(way)) out.add(way)
            }
        }
        return out
    }

    companion object {
        const val ENDPOINT = "https://overpass-api.de/api/interpreter"
        const val SIZE = 0.05
        private const val ATTEMPTS = 3
        private const val MAX_AGE_MS = 180L * 24 * 3600 * 1000

        fun cellOf(lat: Double, lon: Double) = Cell(floor(lat / SIZE).toInt(), floor(lon / SIZE).toInt())

        /** [[id, track, [lat, lon, lat, lon…]], …] : what is read back, a fraction of the answer. */
        fun compact(answer: JSONObject): JSONArray {
            val out = JSONArray()
            val elements = answer.optJSONArray("elements") ?: return out
            for (i in 0 until elements.length()) {
                val e = elements.getJSONObject(i)
                val geometry = e.optJSONArray("geometry") ?: continue
                val flat = JSONArray()
                for (k in 0 until geometry.length()) {
                    val p = geometry.optJSONObject(k) ?: continue
                    flat.put(p.getDouble("lat"))
                    flat.put(p.getDouble("lon"))
                }
                val track = e.optJSONObject("tags")?.optString("leisure") == "track"
                out.put(JSONArray().put(e.getLong("id")).put(if (track) 1 else 0).put(flat))
            }
            return out
        }
    }
}
