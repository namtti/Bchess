package com.bchess

import android.content.SharedPreferences
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
import org.json.JSONArray
import org.json.JSONObject

/** Moves are SAN, separated by spaces. */
data class ChessGame(val name: String, val moves: String)

class GameStore(private val prefs: SharedPreferences) {
    fun all(): List<ChessGame> {
        val a = JSONArray(prefs.getString("games", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it).let { o -> ChessGame(o.getString("name"), o.getString("moves")) } }
    }
    fun save(list: List<ChessGame>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("moves", it.moves)) }
        prefs.edit().putString("games", a.toString()).apply()
    }
}

fun movesOf(sans: String): List<Move> {
    val b = Board()
    val out = mutableListOf<Move>()
    for (t in sans.split(" ").filter { it.isNotEmpty() }) {
        val m = b.legalMoves().find { cleanSan(sanOf(b, it)) == cleanSan(t) } ?: break
        out.add(m); b.doMove(m)
    }
    return out
}

class Parsed(val sans: List<String>, val problem: String?)

/** Scoresheets often have two columns: put the rows back in move-number order. */
private fun byNumber(text: String): String {
    val marks = Regex("""(?<![\d.])(\d{1,3})\s*[.)](?!\d)""").findAll(text).toList()
    if (marks.size < 2) return text
    return text.substring(0, marks[0].range.first) + " " + marks.indices.map { i ->
        val end = if (i + 1 < marks.size) marks[i + 1].range.first else text.length
        marks[i].groupValues[1].toInt() to text.substring(marks[i].range.last + 1, end)
    }.sortedBy { it.first }.joinToString(" ") { it.second }
}

/** Ways a token may have been written or misread. */
private fun variants(t: String): List<String> {
    val out = mutableListOf(t)
    val german = mapOf('S' to 'N', 'L' to 'B', 'T' to 'R', 'D' to 'Q')
    german[t.first()]?.let { out.add(it + t.drop(1)) }
    if (t.length > 2 && t.first() == '8') out.add("B" + t.drop(1))
    if (t.length > 1 && t.first() in "nrqk") out.add(t.first().uppercase() + t.drop(1))
    if (t.length > 2 && t.first() == 'b') out.add("B" + t.drop(1))
    out.addAll(out.toList().filter { it.last() in "lI" }.map { it.dropLast(1) + "1" })
    return out
}

/** Follows the text move by move. Words that are not moves are skipped; a move that is illegal stops the reading. */
fun parseNotation(text: String): Parsed {
    var s = text.replace(Regex("\\{[^}]*\\}|(?m)^\\[.*$"), " ").replace('×', 'x').replace('–', '-').replace('—', '-')
    s = s.replace(Regex("[0Oo]\\s*-\\s*[0Oo]\\s*-\\s*[0Oo]"), "O-O-O").replace(Regex("[0Oo]\\s*-\\s*[0Oo]"), "O-O")
    s = byNumber(s.replace(Regex("1-0|0-1|1/2-1/2|½-½"), " "))
    val tokens = s.split(Regex("[\\s,;|]+")).map { it.trim('.', '*', '"', '\'', '(', ')', ':') }.filter { it.any { c -> c.isLetter() } }
    val board = Board()
    val sans = mutableListOf<String>()
    for (t in tokens) {
        val legal = board.legalMoves().map { it to sanOf(board, it) }
        val hit = variants(t).firstNotNullOfOrNull { v ->
            val c = cleanSan(v)
            legal.find { cleanSan(it.second) == c } ?: legal.find { uci(it.first) == v.replace("-", "").replace("x", "").lowercase() }
        }
        if (hit != null) { sans.add(hit.second); board.doMove(hit.first) }
        else if (t.startsWith("O-O") || Regex("[a-h][1-8]").containsMatchIn(t))
            return Parsed(sans, "Move ${sans.size / 2 + 1} (${if (sans.size % 2 == 0) "White" else "Black"}): \"$t\" is not a legal move")
    }
    return Parsed(sans, null)
}
