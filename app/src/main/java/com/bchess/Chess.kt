package com.bchess

import android.content.Context
import android.graphics.*
import android.view.View
import com.github.bhlangonijr.chesslib.*
import com.github.bhlangonijr.chesslib.move.Move
import java.io.File
import kotlin.math.abs

val NAMES = mapOf('K' to "King", 'Q' to "Queen", 'R' to "Rook", 'B' to "Bishop", 'N' to "Knight")
fun letter(p: Piece) = p.fenSymbol.uppercase()[0]
fun uci(m: Move) = m.toString().lowercase()

/** Turns speech into a legal move. null = not understood or ambiguous. */
fun parseMove(b: Board, heard: String): Move? {
    val words = mapOf("knight" to "N", "night" to "N", "bishop" to "B", "rook" to "R", "queen" to "Q", "king" to "K",
        "alpha" to "a", "bravo" to "b", "be" to "b", "bee" to "b", "charlie" to "c", "see" to "c", "sea" to "c",
        "delta" to "d", "dee" to "d", "echo" to "e", "foxtrot" to "f", "golf" to "g", "gee" to "g", "hotel" to "h", "age" to "h",
        "one" to "1", "won" to "1", "two" to "2", "three" to "3", "four" to "4", "for" to "4", "five" to "5",
        "six" to "6", "seven" to "7", "eight" to "8", "ate" to "8",
        "takes" to "", "take" to "", "captures" to "", "x" to "", "check" to "", "checkmate" to "", "mate" to "",
        "on" to "", "promote" to "", "promotes" to "", "equals" to "")
    val keys = mutableMapOf<String, MutableSet<Move>>()
    fun add(k: String, m: Move) = keys.getOrPut(k) { mutableSetOf() }.add(m)
    for (m in b.legalMoves()) {
        val f = m.from.value().lowercase(); val t = m.to.value().lowercase()
        val p = letter(b.getPiece(m.from))
        if (p == 'K' && abs(f[0] - t[0]) == 2) add(if (t[0] == 'g') "oo" else "ooo", m)
        val pr = if (m.promotion == Piece.NONE) "" else letter(m.promotion).toString()
        val pre = if (p == 'P') "" else p.toString()
        val starts = if (p == 'P') listOf("", f.take(1), f) else listOf(pre, pre + f[0], pre + f[1], pre + f, f)
        for (s in starts) { add(s + t + pr, m); if (pr == "Q") add(s + t, m) }
    }
    var s = heard.replace('0', 'o').replace("-", "").replace(Regex("[+#=!?.,]"), "")
    val low = s.lowercase()
    if ("castl" in low) s = if ("queen" in low || "long" in low) "ooo" else "oo"
    for (toWord in listOf("", "2")) {
        val k = s.split(" ").joinToString("") { w ->
            val l = w.lowercase()
            if (l == "to" || l == "too") toWord else words[l] ?: w
        }
        val hit = keys[k] ?: keys.filterKeys { it.equals(k, true) }.values.flatten().toSet()
        if (hit.size == 1) return hit.first()
    }
    return null
}

/** SAN -> natural speech. */
fun speakable(san: String): String {
    if (san.startsWith("O-O")) return (if (san.startsWith("O-O-O")) "castles queen side" else "castles king side") +
        if ('#' in san) ", checkmate" else if ('+' in san) ", check" else ""
    return san.map { c -> NAMES[c]?.plus(" ") ?: when (c) {
        'x' -> " takes "; '+' -> ", check"; '#' -> ", checkmate"; '=' -> " promotes to "
        in 'a'..'h' -> "${c.uppercase()} "; else -> c.toString() } }.joinToString("")
}

fun position(b: Board): String {
    fun side(s: Side) = Square.values().filter { it != Square.NONE && b.getPiece(it) != Piece.NONE && b.getPiece(it).pieceSide == s }
        .sortedBy { "KQRBNP".indexOf(letter(b.getPiece(it))) }
        .joinToString(", ") { "${NAMES[letter(b.getPiece(it))] ?: "Pawn"} ${it.value()}" }
    return "White: ${side(Side.WHITE)}. Black: ${side(Side.BLACK)}. ${b.sideToMove.name.lowercase()} to move."
}

class Engine(ctx: Context) {
    private val proc = ProcessBuilder(File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so").path).redirectErrorStream(true).start()
    private val out = proc.outputStream.bufferedWriter()
    private val inp = proc.inputStream.bufferedReader()
    private fun send(s: String) { out.write(s + "\n"); out.flush() }
    fun best(fen: String, skill: Int): String {
        send("setoption name Skill Level value $skill"); send("position fen $fen"); send("go movetime 1000")
        while (true) {
            val line = inp.readLine() ?: error("Engine stopped")
            if (line.startsWith("bestmove")) return line.split(" ")[1]
        }
    }
    fun close() = proc.destroy()
}

class BoardView(ctx: Context) : View(ctx) {
    var board = Board(); var flipped = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s) }
    override fun onDraw(c: Canvas) {
        val s = width / 8f
        for (r in 0..7) for (f in 0..7) {
            val x = (if (flipped) 7 - f else f) * s; val y = (if (flipped) r else 7 - r) * s
            p.color = if ((r + f) % 2 == 0) 0xFF7A9461.toInt() else 0xFFEEEDD5.toInt()
            c.drawRect(x, y, x + s, y + s, p)
            val pc = board.getPiece(Square.values()[r * 8 + f])
            if (pc == Piece.NONE) continue
            val g = "♚♛♜♝♞♟"["KQRBNP".indexOf(letter(pc))].toString() + "\uFE0E"
            p.textSize = s * .8f; p.style = Paint.Style.FILL
            p.color = if (pc.pieceSide == Side.WHITE) Color.WHITE else Color.BLACK
            c.drawText(g, x + s / 2, y + s * .78f, p)
            if (pc.pieceSide == Side.WHITE) {
                p.style = Paint.Style.STROKE; p.color = Color.BLACK; p.strokeWidth = 2f
                c.drawText(g, x + s / 2, y + s * .78f, p); p.style = Paint.Style.FILL
            }
        }
    }
}
