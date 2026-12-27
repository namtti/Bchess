package com.bchess

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import com.github.bhlangonijr.chesslib.*
import com.github.bhlangonijr.chesslib.move.Move
import java.io.File
import kotlin.math.abs

val NAMES = mapOf('K' to "King", 'Q' to "Queen", 'R' to "Rook", 'B' to "Bishop", 'N' to "Knight")
fun letter(p: Piece) = p.fenSymbol.uppercase()[0]
fun uci(m: Move) = m.toString().lowercase()

/** Turns speech into a legal move. null = not understood or ambiguous. */
fun parseMove(b: Board, heard: String, lang: Int): Move? {
    val words = if (lang == 1) DE else if (lang == 2) VI else mapOf("knight" to "N", "night" to "N", "bishop" to "B", "rook" to "R", "queen" to "Q", "king" to "K",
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
    if (listOf("castl", "rochade", "nhập thành").any { it in low })
        s = if (listOf("queen", "long", "lang", "groß", "xa").any { it in low }) "ooo" else "oo"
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

fun table(v: String) = v.split(" ").associate { it.substringBefore(':') to it.substringAfter(':') }
val DE = table("springer:N läufer:B turm:R dame:Q könig:K bauer: schlägt: nach: auf: schach: matt: eins:1 zwei:2 drei:3 vier:4 fünf:5 sechs:6 sieben:7 acht:8 be:b ce:c de:d ef:f ge:g ha:h")
val VI = table("mã:N tượng:B xe:R hậu:Q vua:K tốt: ăn: đến: chiếu: hết: phong: một:1 mốt:1 hai:2 ba:3 bốn:4 tư:4 năm:5 lăm:5 sáu:6 bảy:7 tám:8 bê:b bờ:b xê:c cờ:c đê:d đờ:d ép:f gờ:g ghê:g hát:h")

class Words(val locale: String, list: String) {
    private val w = list.split("|")
    val king = w[0]; val queen = w[1]; val rook = w[2]; val bishop = w[3]; val knight = w[4]; val pawn = w[5]
    val takes = w[6]; val check = w[7]; val mate = w[8]; val short = w[9]; val long = w[10]
    val white = w[11]; val black = w[12]; val toMove = w[13]; val you = w[14]; val me = w[15]
    val right = w[16]; val wrong = w[17]; val unclear = w[18]; val draw = w[19]; val promo = w[20]
    fun piece(c: Char) = w["KQRBNP".indexOf(c)]
}
val LANGS = listOf(
    Words("en-US", "King|Queen|Rook|Bishop|Knight|Pawn|takes|check|checkmate|castles king side|castles queen side|White|Black|to move|You played|I play|Correct|Wrong, try again|Not clear, say it again|Draw|promotes to"),
    Words("de-DE", "König|Dame|Turm|Läufer|Springer|Bauer|schlägt|Schach|Schachmatt|kurze Rochade|lange Rochade|Weiß|Schwarz|am Zug|Du spielst|Ich spiele|Richtig|Falsch, noch einmal|Nicht verstanden, bitte wiederholen|Remis|wird"),
    Words("vi-VN", "Vua|Hậu|Xe|Tượng|Mã|Tốt|ăn|chiếu|chiếu hết|nhập thành gần|nhập thành xa|Trắng|Đen|đi trước|Bạn đi|Máy đi|Đúng rồi|Sai, hãy thử lại|Chưa rõ, hãy nói lại|Hòa cờ|phong"))

fun sq(s: String, lang: Int) = if (lang == 2) listOf("a", "bê", "xê", "đê", "e", "ép", "gờ", "hát")[s[0].lowercaseChar() - 'a'] + " " + s[1]
    else "${s[0].uppercaseChar()} ${s[1]}"

fun speakable(san: String, lang: Int): String {
    val w = LANGS[lang]
    val end = if ('#' in san) ", ${w.mate}" else if ('+' in san) ", ${w.check}" else ""
    if (san.startsWith("O-O")) return (if (san.startsWith("O-O-O")) w.long else w.short) + end
    return san.trimEnd('+', '#').map { c -> when (c) {
        in "KQRBN" -> " " + w.piece(c) + " "
        'x' -> " ${w.takes} "; '=' -> " ${w.promo} "
        in 'a'..'h' -> " " + sq("${c}0", lang).dropLast(2) + " "
        else -> c.toString() } }.joinToString("") + end
}

/** One entry per spoken chunk, so that pauses can go between pieces. */
fun position(b: Board, lang: Int): List<String> {
    val w = LANGS[lang]
    val out = mutableListOf<String>()
    for (side in listOf(Side.WHITE, Side.BLACK)) {
        out.add(if (side == Side.WHITE) w.white else w.black)
        Square.values().filter { it != Square.NONE && b.getPiece(it) != Piece.NONE && b.getPiece(it).pieceSide == side }
            .sortedBy { "KQRBNP".indexOf(letter(b.getPiece(it))) }
            .forEach { out.add(w.piece(letter(b.getPiece(it))) + " " + sq(it.value(), lang)) }
    }
    out.add((if (b.sideToMove == Side.WHITE) w.white else w.black) + " " + w.toMove)
    return out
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
    var board = Board(); var flipped = false; var pieces = true; var last: Move? = null
    var selected: Square? = null
    var onSquare: (Square) -> Unit = {}
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s) }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            var f = (e.x * 8 / width).toInt().coerceIn(0, 7); var r = 7 - (e.y * 8 / height).toInt().coerceIn(0, 7)
            if (flipped) { f = 7 - f; r = 7 - r }
            onSquare(Square.values()[r * 8 + f]); invalidate()
        }
        return true
    }
    override fun onDraw(c: Canvas) {
        val s = width / 8f
        val targets = board.legalMoves().filter { it.from == selected }.map { it.to }
        for (r in 0..7) for (f in 0..7) {
            val col = if (flipped) 7 - f else f; val row = if (flipped) r else 7 - r
            val x = col * s; val y = row * s
            val square = Square.values()[r * 8 + f]
            val dark = (r + f) % 2 == 0
            p.style = Paint.Style.FILL
            p.color = (if (dark) 0xFFB58863 else 0xFFF0D9B5).toInt()
            c.drawRect(x, y, x + s, y + s, p)
            if (square == selected || (pieces && (square == last?.from || square == last?.to))) {
                p.color = 0x779BC700; c.drawRect(x, y, x + s, y + s, p)
            }
            p.color = (if (dark) 0xFFF0D9B5 else 0xFFB58863).toInt()
            p.textSize = s * .24f; p.isFakeBoldText = true
            p.textAlign = Paint.Align.LEFT
            if (col == 0) c.drawText("${r + 1}", x + 3, y + s * .25f, p)
            p.textAlign = Paint.Align.RIGHT
            if (row == 7) c.drawText("${"abcdefgh"[f]}", x + s - 3, y + s - 4, p)
            p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = false
            val pc = board.getPiece(square)
            if (pieces && pc != Piece.NONE) {
                val g = "♚♛♜♝♞♟"["KQRBNP".indexOf(letter(pc))].toString() + "\uFE0E"
                p.textSize = s * .82f
                p.color = if (pc.pieceSide == Side.WHITE) Color.WHITE else Color.BLACK
                c.drawText(g, x + s / 2, y + s * .8f, p)
                if (pc.pieceSide == Side.WHITE) {
                    p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Color.BLACK
                    c.drawText(g, x + s / 2, y + s * .8f, p); p.style = Paint.Style.FILL
                }
            }
            if (square in targets) { p.color = 0x66146414; c.drawCircle(x + s / 2, y + s / 2, s * .16f, p) }
        }
    }
}
