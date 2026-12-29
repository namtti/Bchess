package com.bchess

import android.content.SharedPreferences

val GROUPS = listOf("Pawn", "Knight", "Bishop", "Rook", "Queen", "King")
val GROUP_ICONS = listOf("♟", "♞", "♝", "♜", "♛", "♚").map { it + "\uFE0E" }

/** More than 6 pieces (not counting kings and pawns) is not an ending yet: "King". Otherwise the strongest piece left. */
fun autoGroup(fen: String): String {
    val pieces = fen.substringBefore(' ').lowercase().filter { it in "qrbn" }
    return when {
        pieces.length > 6 -> "King"
        'q' in pieces -> "Queen"
        'r' in pieces -> "Rook"
        'b' in pieces -> "Bishop"
        'n' in pieces -> "Knight"
        else -> "Pawn"
    }
}

/** Stored as "FEN | solution | label | group"; only the FEN is required. */
data class Tactic(val fen: String, val solution: String, val label: String, val chosen: String) {
    val group get() = if (chosen in GROUPS) chosen else autoGroup(fen)
    val blackToMove get() = fen.split(" ").getOrNull(1) == "b"
    fun line() = "$fen | $solution | $label | $chosen"

    companion object {
        fun parse(line: String): Tactic {
            val p = line.split("|").map { it.trim() }
            return Tactic(p[0], p.getOrElse(1) { "" }, p.getOrElse(2) { "" }, p.getOrElse(3) { "" })
        }
    }
}

class TacticStore(private val prefs: SharedPreferences) {
    private val samples = "6k1/5ppp/8/8/8/8/5PPP/4R1K1 w - - 0 1 | Re8#\n" +
        "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4 | Qxf7#"

    fun text() = prefs.getString("t", samples)!!
    fun saveText(t: String) = prefs.edit().putString("t", t).apply()
    fun all() = text().lines().filter { it.isNotBlank() }.map { Tactic.parse(it) }
    private fun save(list: List<Tactic>) = saveText(list.joinToString("\n") { it.line() })
    fun group(name: String) = all().filter { it.group == name }

    /** Older versions stored whole lines, so only the FEN part is compared. */
    fun solved(): Set<String> = prefs.getStringSet("solved", emptySet())!!.map { it.substringBefore("|").trim() }.toSet()
    fun markSolved(fen: String) = prefs.edit().putStringSet("solved", solved() + fen).apply()
    fun resetSolved() = prefs.edit().remove("solved").apply()

    fun delete(fen: String) = save(all().filter { it.fen != fen })
    fun move(fen: String, group: String) = save(all().map { if (it.fen == fen) it.copy(chosen = group) else it })

    fun add(lines: List<String>): Int {
        val old = all()
        val known = old.map { it.fen }.toMutableSet()
        val new = lines.map { Tactic.parse(it) }.filter { known.add(it.fen) }
        if (new.isNotEmpty()) save(old + new)
        return new.size
    }
}
