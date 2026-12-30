package fr.foulee.app.domain

import kotlin.math.abs
import kotlin.math.roundToInt

/** A quantity as written: meters ('m'), seconds ('s') or laps of a circuit ('t', "tour", "t."). */
data class Qty(val unit: Char, val value: Double)

/** One element of a part: [reps] times [qty] ("2 × 400 m" inside a block). */
data class TitleItem(val reps: Int, val qty: Qty)

/** "5 × (400 m + 300 m)" ([grouped]), "4 × 600 m" or "2000 m": [count] times the [items]. */
data class TitlePart(val count: Int, val items: List<TitleItem>, val grouped: Boolean)

/** What a Strava title written by Eloi says. [recoveries]: as written in the title, else in the "Récup : …" line of the description. */
class ParsedTitle(val parts: List<TitlePart>, val recoveries: List<Qty>, val hill: Boolean) {
    private fun expand(list: List<TitlePart>) = list.flatMap { p -> (1..p.count).flatMap { p.items.flatMap { i -> List(i.reps) { i.qty } } } }

    /** The efforts in the order they were to be run. "n × a + b + c" without parentheses has two readings: n × a then b then c, or n × (a + b + c). */
    val readings: List<List<Qty>>
        get() {
            val literal = expand(parts)
            val first = parts.first()
            val ambiguous = parts.size >= 2 && first.count > 1 && !first.grouped && parts.drop(1).all { it.count == 1 && !it.grouped && it.items.all { i -> i.reps == 1 } }
            return if (!ambiguous) listOf(literal) else listOf(literal, expand(listOf(TitlePart(first.count, parts.flatMap { it.items }, true))))
        }
}

/**
 * Reads the structure of a session from the title Eloi wrote on Strava ("Spé 5 km - 3 x 1000 m + 5 x 200 m ( r : 2 min + 100 m )").
 * Rules: what was chosen by hand in the app wins, then what the watch measured. The title never replaces a measured figure: it only puts the
 * measured efforts back in the order they were run, and gives the session when neither the laps nor the elevation show it.
 * A title the app wrote itself (signature at the end of the description) is never read back. Port: desktop/core/src/stravatitle.ts.
 */
object StravaTitle {
    private const val NBSP = "\u00a0"

    // Same share for every written / measured ratio of a unit: "1 min" written for 1 km laps stays consistent, a different session does not
    private const val TOLERANCE = 0.25

    private val longOrEasy = Regex("sortie longue|footing|endurance|(^|[^a-zà-ÿ])e?ef([^a-zà-ÿ]|$)")
    private val keyword = Regex("fraction|(^|[^a-zà-ÿ])sp[eé]([^a-zà-ÿ]|$)|vma|piste|c[oô]tes?|seuil|tempo|pyramide")

    private fun normalize(text: String): String = text.lowercase()
        .replace('\u00a0', ' ').replace('\u202f', ' ').replace('\u2019', '\'').replace('′', '\'').replace("″", "\"").replace("''", "\"")
        // Emojis, arrows and other symbols say nothing about the structure
        .replace(Regex("[^a-z0-9à-ÿœ \\n+\\-/:()|×*'\".,@]"), " ")
        // Paces and intensity words
        .replace(Regex("@\\s*(\\d{1,2}:\\d\\d(\\s*/\\s*km)?|\\d+\\s*km\\b|\\d+\\s*k\\b|[a-zà-ÿ]+)"), " ")
        .replace(Regex("au train|à bloc|(?<![a-zà-ÿ])(rapides?|vite)(?![a-zà-ÿ])"), " ")
        .replace(Regex("(\\d|\\))\\s*[x×*]\\s*(?=[\\d(])"), "$1×")
        .replace(Regex("[ \\t]+"), " ").trim()

    /** Cuts on " - ", " : " or " | " outside parentheses: prefix, session, comment. */
    private fun segments(text: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var from = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '(') {
                depth++
            } else if (c == ')') {
                depth--
            } else if (depth <= 0 && c in "-:|" && i > 0 && i + 1 < text.length && text[i - 1] == ' ' && text[i + 1] == ' ' && !text.substring(0, i).trimEnd().endsWith(" r")) {
                out += text.substring(from, i).trim()
                from = i + 1
            }
            i++
        }
        out += text.substring(from).trim()
        return out.filter { it.isNotEmpty() }
    }

    private val minutes = Regex("^(\\d+)\\s*(?:minutes?|mins?|mn)(?![a-zà-ÿ])(?:\\s*([0-5]?\\d)(?![\\d×])(?!\\s*(?:m|km|min|mn|t|tours?)(?![a-zà-ÿ]))(?:\\s*(?:secondes?|sec|s)(?![a-zà-ÿ]))?)?")
    private val quote = Regex("^(\\d+)\\s*'\\s*(\\d{1,2})?\"?")
    private val seconds = Regex("^(\\d+)\\s*(?:(?:secondes?|sec|s)(?![a-zà-ÿ])|\")")
    private val kilometers = Regex("^(\\d+(?:[.,]\\d+)?)\\s*km(?![a-zà-ÿ])")
    private val meters = Regex("^(\\d+)\\s*m(?![a-zà-ÿ'])")
    private val tours = Regex("^(\\d+)\\s*(?:tours?(?![a-zà-ÿ])|t\\.|t(?![a-zà-ÿ.]))")
    private val times = Regex("^(\\d+)×")

    private class Cursor(val s: String) {
        var i = 0
        fun spaces() {
            while (i < s.length && s[i] == ' ') i++
        }
        fun match(r: Regex): MatchResult? {
            spaces()
            val m = r.find(s.substring(i)) ?: return null
            i += m.value.length
            return m
        }
        fun eat(c: Char): Boolean {
            spaces()
            if (i < s.length && s[i] == c) {
                i++
                return true
            }
            return false
        }

        /** The content of the parentheses opening here, or null. */
        fun parentheses(): String? {
            spaces()
            if (i >= s.length || s[i] != '(') return null
            var depth = 0
            for (j in i until s.length) {
                if (s[j] == '(') depth++
                if (s[j] == ')' && --depth == 0) return s.substring(i + 1, j).also { i = j + 1 }
            }
            return null
        }
    }

    private fun quantity(c: Cursor, bare: Boolean): Qty? {
        c.match(minutes)?.let { return Qty('s', it.groupValues[1].toInt() * 60.0 + (it.groupValues[2].toIntOrNull() ?: 0)) }
        c.match(quote)?.let { return Qty('s', it.groupValues[1].toInt() * 60.0 + (it.groupValues[2].toIntOrNull() ?: 0)) }
        c.match(seconds)?.let { return Qty('s', it.groupValues[1].toDouble()) }
        c.match(kilometers)?.let { return Qty('m', it.groupValues[1].replace(',', '.').toDouble() * 1000) }
        c.match(meters)?.let { return Qty('m', it.groupValues[1].toDouble()) }
        c.match(tours)?.let { return Qty('t', it.groupValues[1].toDouble()) }
        // "10 × 400": after a number of times, a bare number of 100 or more is a distance
        if (bare) c.match(Regex("^(\\d{3,5})(?![\\d×:.,'\"])"))?.let { return Qty('m', it.groupValues[1].toDouble()) }
        return null
    }

    /** "r : 30 sec + 1 min / 200 m descente": the quantities; empty when it cannot be read. */
    private fun recoveryList(text: String): List<Qty> {
        val cleaned = text.replace(Regex("(?<![a-zà-ÿ])(trot|marche|descentes?|de récup\\w*|lent)(?![a-zà-ÿ])"), " ").trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split(Regex("\\+|/| - |, |(?<![a-zà-ÿ])(?:et|ou|puis)(?![a-zà-ÿ])")).map { piece ->
            val c = Cursor(piece.trim())
            val q = quantity(c, false) ?: return emptyList()
            c.spaces()
            if (c.i < c.s.length) return emptyList()
            q
        }
    }

    private val recoveryStart = Regex("^\\s*(?:r|récup\\w*|recup\\w*)(?![a-zà-ÿ])\\s*:?")

    /** "( r : … )" or "( 200 m récup )": the quantities, an empty list when unreadable, null when the parentheses are not about recoveries. */
    private fun asRecovery(inside: String): List<Qty>? {
        recoveryStart.find(inside)?.let { return recoveryList(inside.substring(it.value.length)) }
        return if (Regex("récup|recup").containsMatchIn(inside)) recoveryList(inside.replace(Regex("récup\\w*|recup\\w*"), " ")) else null
    }

    private class Sequence(val parts: List<TitlePart>, val recoveries: List<Qty>)

    /** bloc { "+" bloc } from the cursor. Null when a block cannot be read. */
    private fun sequence(c: Cursor, recoveries: MutableList<Qty>, depth: Int): List<TitlePart>? {
        val parts = mutableListOf<TitlePart>()
        while (true) {
            var count = 1
            var counted = false
            while (true) {
                val m = c.match(times) ?: break
                count *= m.groupValues[1].toInt()
                counted = true
            }
            if (count !in 1..60) return null
            c.spaces()
            var part: TitlePart? = null
            if (c.i < c.s.length && c.s[c.i] == '(') {
                if (depth > 0) return null
                var inside = c.parentheses() ?: return null
                // "( 200 m + 300 m | r : 100 m + 150 m )"
                val bar = inside.indexOf('|')
                if (bar >= 0) {
                    asRecovery(inside.substring(bar + 1))?.let { recoveries += it }
                    inside = inside.substring(0, bar)
                }
                val sub = Cursor(inside.trim())
                val inner = sequence(sub, recoveries, depth + 1) ?: return null
                sub.spaces()
                if (sub.i < sub.s.length) return null
                part = TitlePart(count, inner.flatMap { p -> p.items.map { TitleItem(it.reps * p.count, it.qty) } }, true)
            } else {
                val q = quantity(c, counted) ?: return null
                // "100 m lent", "30 sec récup": a recovery written among the efforts; "ef", "échauffement": not part of the session
                val role = c.match(Regex("^(lent|trot|récup\\w*|recup\\w*)(?![a-zà-ÿ])"))
                val outside = c.match(Regex("^(e?ef|échauffement|retour au calme)(?![a-zà-ÿ])"))
                if (role != null) {
                    recoveries += q
                } else if (outside == null) part = TitlePart(count, listOf(TitleItem(1, q)), false)
            }
            part?.let { parts += it }
            // Recoveries in parentheses, or "r 1'15"
            while (true) {
                val before = c.i
                val inside = c.parentheses()
                if (inside != null) {
                    val r = asRecovery(inside)
                    if (r != null) {
                        recoveries += r
                    } else if (inside.any { it.isDigit() }) return null
                    continue
                }
                c.i = before
                if (c.match(Regex("^r\\s*:?\\s*(?=\\d)")) != null) {
                    quantity(c, false)?.let { recoveries += it }
                    continue
                }
                c.i = before
                break
            }
            if (!c.eat('+')) break
            // "Échauffement + 2 x 3 km"
            c.match(Regex("^(échauffement|retour au calme)\\s*\\+"))
        }
        return parts
    }

    private fun readSegment(segment: String): Pair<Sequence, String>? {
        var text = segment
        var prefix = ""
        // "Pyramide 1 min + 2 min", "Fractionné 2 x 10 x 45 sec": the words before the first number are the prefix
        val start = text.indexOfFirst { it.isDigit() || it == '(' }
        if (start < 0) return null
        if (start > 0) {
            prefix = text.substring(0, start)
            text = text.substring(start)
            val onlyWarmup = Regex("^\\s*(échauffement|retour au calme)\\s*\\+\\s*$").matches(prefix)
            if (!onlyWarmup && !keyword.containsMatchIn(prefix) && !longOrEasy.containsMatchIn(prefix)) return null
        }
        val c = Cursor(text)
        val recoveries = mutableListOf<Qty>()
        val parts = sequence(c, recoveries, 0) ?: return null
        c.spaces()
        val rest = c.s.substring(c.i).trim()
        // Words may follow, never more of a structure
        if (parts.isEmpty() || rest.any { it.isDigit() } || rest.startsWith("+") || rest.startsWith("×")) return null
        return Sequence(parts, recoveries) to prefix
    }

    /** Null when the title is the app's own, is not a session, or cannot be read entirely. */
    fun parse(name: String, description: String, labels: List<String> = emptyList()): ParsedTitle? {
        // Figures added under his own description leave the title his
        if (description.trim().endsWith(StravaTextBuilder.SIGNATURE) && !description.contains(StravaTextBuilder.APPENDED)) return null
        if (labels.any { it.equals("LongRun", ignoreCase = true) }) return null
        val segments = segments(normalize(name))
        for ((index, segment) in segments.withIndex()) {
            val (seq, own) = readSegment(segment) ?: continue
            val prefix = segments.take(index).joinToString(" ") + " " + own
            // A long run or a footing stays one, whatever blocks it holds
            if (longOrEasy.containsMatchIn(prefix) || longOrEasy.containsMatchIn(segment)) return null
            // A single quantity is no structure ("Spé 5 km" is only the prefix): look further
            if (seq.parts.none { it.count > 1 } && seq.parts.sumOf { it.items.size } < 2) continue
            val recoveries = seq.recoveries.ifEmpty {
                description.lines().firstNotNullOfOrNull { line ->
                    Regex("^\\s*(?:r|récup\\w*|recup\\w*)\\s*:\\s*(.+)$").find(normalize(line))?.let { recoveryList(it.groupValues[1]) }
                } ?: emptyList()
            }
            return ParsedTitle(seq.parts, recoveries, Regex("c[oô]tes?").containsMatchIn(prefix))
        }
        return null
    }

    private fun label(q: Qty): String = when (q.unit) {
        'm' -> if (q.value >= 3000) "${Insights.dec(q.value / 1000, 1)}${NBSP}km" else "${q.value.roundToInt()}${NBSP}m"
        't' -> "${q.value.roundToInt()}${NBSP}t."
        else -> {
            val s = q.value.roundToInt()
            val m = s / 60
            val r = s % 60
            if (m == 0) "$r${NBSP}s" else if (r != 0) "$m${NBSP}min${NBSP}${r.toString().padStart(2, '0')}" else "$m${NBSP}min"
        }
    }

    private fun recoveriesText(labels: List<String>): String {
        val shown = if (labels.distinct().size == 1) labels.distinct() else labels
        return if (shown.isNotEmpty() && shown.size < Intervals.MAX_RECOVERIES_IN_TITLE) " (r$NBSP: ${shown.joinToString(" + ")})" else ""
    }

    /** The title of a session known only from what Eloi wrote. */
    fun render(p: ParsedTitle): String {
        val only = p.parts.singleOrNull()?.takeIf { p.hill && !it.grouped && it.items.single().qty.unit == 'm' }
        if (only != null) return "${only.count}$NBSP× côte de ${label(only.items.single().qty)}"
        fun item(i: TitleItem) = (if (i.reps > 1) "${i.reps} × " else "") + label(i.qty)
        val efforts = p.parts.joinToString(" + ") { part ->
            if (part.grouped && (part.items.size > 1 || part.items.single().reps > 1)) {
                (if (part.count > 1) "${part.count} × " else "") + "(${part.items.joinToString(" + ") { item(it) }})"
            } else {
                (if (part.count > 1) "${part.count} × " else "") + item(part.items.single())
            }
        }
        return efforts + recoveriesText(p.recoveries.map { label(it) })
    }

    /**
     * The measured efforts in the order they were run ("1000 m + 1900 m + 3 × 1000 m" rather than "4 × 1000 m + 1900 m"), when the title
     * announces them in that order: same number of efforts, one written value per type, and written / measured in a constant ratio per unit
     * (a title in minutes or laps of circuit for efforts measured in meters stays consistent). Every figure comes from the laps.
     * Null when the title already says it that way or does not match.
     */
    fun reorder(a: IntervalAnalysis, p: ParsedTitle): String? {
        val work = a.laps.filter { it.role == LapRole.WORK }
        val groups = work.map { it.group ?: return null }
        val runs = mutableListOf<Pair<Int, Int>>()
        for (g in groups) if (runs.lastOrNull()?.first == g) runs[runs.size - 1] = g to runs.last().second + 1 else runs += g to 1
        // Every type already in one piece, or a repeating block already written as run
        if (runs.size == groups.distinct().size || Intervals.layout(a).block) return null
        val matches = p.readings.any { reading ->
            // A title with a single kind of effort says nothing about their order
            if (reading.size != work.size || reading.distinct().size < 2) return@any false
            if (groups.indices.groupBy { groups[it] }.values.any { idx -> idx.map { reading[it] }.distinct().size != 1 }) return@any false
            reading.indices.groupBy { reading[it].unit }.all { (unit, idx) ->
                val ratios = idx.map { (if (unit == 's') work[it].lap.duration!! else work[it].lap.distance!!) / reading[it].value }
                val sorted = ratios.sorted()
                val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
                median > 0 && ratios.all { abs(it - median) / median <= TOLERANCE }
            }
        }
        if (!matches) return null
        fun written(part: List<Int>): String {
            val list = mutableListOf<Pair<Int, Int>>()
            for (g in part) if (list.lastOrNull()?.first == g) list[list.size - 1] = g to list.last().second + 1 else list += g to 1
            return list.joinToString(" + ") { (g, n) -> (if (n > 1) "$n × " else "") + a.groups[g].label }
        }
        // The whole session twice over (1 + 2 + 3 + 2 + 1 min, two times): written as a block
        val length = (2..groups.size / 2).firstOrNull { len -> groups.size % len == 0 && groups.indices.all { groups[it] == groups[it % len] } }
        val efforts = if (length != null) "${groups.size / length} × (${written(groups.take(length))})" else written(groups)
        return efforts + recoveriesText(runs.mapNotNull { a.groups[it.first].recovery?.label }.distinct())
    }

    /** The title of a run: the laps (in the order of the Strava title when it agrees), else the hills of the elevation curve, else the Strava title. */
    fun resolve(laps: IntervalAnalysis?, hills: String?, parsed: ParsedTitle?): String? = when {
        laps != null -> parsed?.let { reorder(laps, it) } ?: laps.title
        hills != null -> hills
        else -> parsed?.let { render(it) }
    }
}
