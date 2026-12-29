package com.bchess

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import com.github.bhlangonijr.chesslib.*
import com.github.bhlangonijr.chesslib.move.Move
import com.github.bhlangonijr.chesslib.move.MoveList
import kotlin.math.abs

val NAMES = mapOf('K' to "King", 'Q' to "Queen", 'R' to "Rook", 'B' to "Bishop", 'N' to "Knight")
fun letter(p: Piece) = p.fenSymbol.uppercase()[0]
fun uci(m: Move) = m.toString().lowercase()

fun sanOf(b: Board, m: Move): String = MoveList(b.fen).also { it.add(m) }.toSanArray()[0]
fun cleanSan(x: String) = x.replace("0-0-0", "O-O-O").replace("0-0", "O-O").replace(Regex("[+#!?=x]"), "")

private val EN: Map<String, String> = table(
    "knight:N knights:N night:N nite:N nights:N bishop:B bishops:B rook:R rock:R ruk:R brook:R look:R queen:Q clean:Q king:K " +
    "alpha:a alfa:a hey:a bravo:b be:b bee:b charlie:c see:c sea:c si:c delta:d dee:d the:d echo:e foxtrot:f eff:f golf:g gee:g jee:g hotel:h age:h " +
    "one:1 won:1 two:2 three:3 tree:3 free:3 four:4 for:4 fore:4 five:5 six:6 sex:6 sicks:6 seven:7 eight:8 ate:8 " +
    "before:b4 nine:N takes: take: captures: capture: x: check: checkmate: mate: on: promote: promotes: equals: pawn:")

private fun words(lang: Int) = if (lang == 1) DE else if (lang == 2) VI else EN

private fun moveKeys(b: Board): Map<String, Set<Move>> {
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
    return keys
}

private fun normalize(heard: String, lang: Int, toWord: String): String {
    var s = heard.replace('0', 'o').replace("-", "").replace(Regex("[+#=!?.,]"), "")
    val low = s.lowercase()
    if (listOf("castl", "rochade", "nhập thành").any { it in low })
        s = if (listOf("queen", "long", "lang", "groß", "xa").any { it in low }) "ooo" else "oo"
    val w = words(lang)
    return s.split(" ").joinToString("") { x ->
        val l = x.lowercase()
        if (l == "to" || l == "too") toWord else w[l] ?: x
    }
}

/** Turns speech into a legal move. null = not understood or ambiguous. */
fun parseMove(b: Board, heard: String, lang: Int): Move? {
    val keys = moveKeys(b)
    for (toWord in listOf("", "2")) {
        val k = normalize(heard, lang, toWord)
        val hit = keys[k] ?: keys.filterKeys { it.equals(k, true) }.values.flatten().toSet()
        if (hit.size == 1) return hit.first()
    }
    return null
}

/** Edit distance where letters that sound alike (b c d e g) are cheap to confuse. */
private fun distance(a: String, b: String): Double {
    var prev = DoubleArray(b.length + 1) { it.toDouble() }
    for (i in 1..a.length) {
        val cur = DoubleArray(b.length + 1); cur[0] = i.toDouble()
        for (j in 1..b.length) {
            val x = a[i - 1]; val y = b[j - 1]
            val cost = if (x == y) 0.0 else if (x in "bcdeg" && y in "bcdeg") 0.5 else 1.0
            cur[j] = minOf(prev[j - 1] + cost, prev[j] + 1, cur[j - 1] + 1)
        }
        prev = cur
    }
    return prev[b.length]
}

/** Closest legal move when nothing matches exactly. The app must ask the player to confirm it. */
fun guessMove(b: Board, options: List<String>, lang: Int): Move? {
    val keys = moveKeys(b)
    val score = mutableMapOf<Move, Double>()
    options.forEachIndexed { n, heard ->
        val h = normalize(heard, lang, "2").lowercase()
        if (h.length in 2..7) for ((k, moves) in keys) {
            val d = distance(h, k.lowercase()) + n * 0.05
            for (m in moves) if (d < (score[m] ?: 99.0)) score[m] = d
        }
    }
    val best = score.minByOrNull { it.value } ?: return null
    return if (best.value <= 1.2) best.key else null
}

/** Phrases the speech recogniser should expect in this position. */
fun expectedPhrases(b: Board, lang: Int): ArrayList<String> {
    val out = LinkedHashSet<String>()
    val nato = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel")
    for (m in b.legalMoves()) {
        out.add(speakable(sanOf(b, m).trimEnd('+', '#'), lang))
        if (lang == 0) {
            val t = m.to.value().lowercase()
            val p = letter(b.getPiece(m.from))
            out.add((if (p == 'P') "" else NAMES[p] + " ") + nato[t[0] - 'a'] + " " + t[1])
        }
    }
    return ArrayList(out.map { it.trim() })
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

class Line(val score: Int, val pv: List<String>)

class Engine(path: String) {
    private val proc = ProcessBuilder(path).redirectErrorStream(true).start()
    private val out = proc.outputStream.bufferedWriter()
    private val inp = proc.inputStream.bufferedReader()
    @Synchronized private fun send(s: String) { out.write(s + "\n"); out.flush() }
    fun best(fen: String, skill: Int): String {
        send("setoption name MultiPV value 1")
        send("setoption name Skill Level value $skill"); send("position fen $fen"); send("go movetime 1000")
        while (true) {
            val line = inp.readLine() ?: error("Engine stopped")
            if (line.startsWith("bestmove")) return line.split(" ")[1]
        }
    }
    /** Full strength search. Scores are from the side to move; mates are near 100000. */
    fun analyze(fen: String, ms: Int, lines: Int = 1, only: String? = null): List<Line> {
        send("setoption name Skill Level value 20"); send("setoption name MultiPV value $lines")
        send("position fen $fen")
        send("go movetime $ms" + if (only != null) " searchmoves $only" else "")
        val found = sortedMapOf<Int, Line>()
        while (true) {
            val text = inp.readLine() ?: error("Engine stopped")
            if (text.startsWith("bestmove")) return found.values.toList()
            val t = text.split(" ")
            val sc = t.indexOf("score"); val pv = t.indexOf("pv")
            if (sc < 0 || pv < 0 || "lowerbound" in t || "upperbound" in t) continue
            val n = t[sc + 2].toInt()
            val score = if (t[sc + 1] == "mate") (if (n > 0) 100000 - n else -100000 - n) else n
            val mp = t.indexOf("multipv")
            found[if (mp < 0) 1 else t[mp + 1].toInt()] = Line(score, t.drop(pv + 1))
        }
    }
    /** Endless analysis: start() then read() on a worker thread, stop() from any thread. */
    fun start(fen: String) {
        send("setoption name MultiPV value 3"); send("position fen $fen"); send("go infinite")
    }
    fun stop() = send("stop")
    fun read(update: (Int, List<Line>) -> Unit) {
        val found = sortedMapOf<Int, Line>()
        var shown = 0L
        var depth = 0
        while (true) {
            val text = inp.readLine() ?: return
            if (text.startsWith("bestmove")) { if (found.isNotEmpty()) update(depth, found.values.toList()); return }
            val t = text.split(" ")
            val sc = t.indexOf("score"); val pv = t.indexOf("pv")
            if (sc < 0 || pv < 0 || "lowerbound" in t || "upperbound" in t) continue
            val n = t[sc + 2].toInt()
            val score = if (t[sc + 1] == "mate") (if (n > 0) 100000 - n else -100000 - n) else n
            val mp = t.indexOf("multipv"); val d = t.indexOf("depth")
            if (d >= 0) depth = t[d + 1].toInt()
            found[if (mp < 0) 1 else t[mp + 1].toInt()] = Line(score, t.drop(pv + 1))
            val now = System.currentTimeMillis()
            if (now - shown > 300) { shown = now; update(depth, found.values.toList()) }
        }
    }
    fun close() = proc.destroy()
}

fun scanGame(e: Engine?, game: String, found: MutableList<String>, stop: () -> Boolean, progress: (Int) -> Unit) {
    fun tag(name: String) = Regex("\\[$name \"([^\"]*)\"]").find(game)?.groupValues?.get(1)
    val startPos = tag("FEN")
    var body = game.replace(Regex("\\{[^}]*\\}"), " ").replace(Regex("(?m)^\\[.*$"), " ").replace(Regex(";.*|\\$\\d+"), " ")
    while ('(' in body) { val n = body.replace(Regex("\\([^()]*\\)"), " "); if (n == body) break; body = n }
    val tokens = body.replace(Regex("1-0|0-1|1/2-1/2|\\*|\\d+\\.+"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
    val names = listOfNotNull(tag("White"), tag("Black")).filter { it != "?" }.joinToString(" - ")

    // A puzzle: starting position given and only a short solution.
    if (startPos != null && tokens.size <= 15) {
        found.add("$startPos | ${tokens.joinToString(" ")} | $names")
        return
    }
    if (e == null) error("No engine")
    val b = Board()
    if (startPos != null) b.loadFromFen(startPos)
    var skip = 0
    var previous: Move? = null
    var wasCapture = false
    for ((ply, token) in tokens.withIndex()) {
        if (stop()) return
        progress(ply / 2 + 1)
        if (skip > 0) skip--
        else if (b.legalMoves().size > 1) {
            val quick = e.analyze(b.fen, 300, 2)
            if (isTactic(quick)) {
                val deep = e.analyze(b.fen, 1500, 2)
                val first = if (isTactic(deep)) b.legalMoves().find { uci(it) == deep[0].pv[0] } else null
                val recapture = first != null && wasCapture && first.to == previous?.to
                if (first != null && !recapture) {
                    val num = b.fen.split(" ")[5]
                    found.add("${b.fen} | ${solutionLine(b.fen, deep[0].pv)} | ${"$names, move $num".trim(',', ' ')}")
                    skip = 3
                }
            }
        }
        val next = b.legalMoves().find { cleanSan(sanOf(b, it)) == cleanSan(token) } ?: break
        wasCapture = b.getPiece(next.to) != Piece.NONE
        previous = next
        b.doMove(next)
    }
}

/** Exactly one move wins: it is clearly winning and clearly better than the second choice. */
private fun isTactic(lines: List<Line>) =
    lines.size > 1 && lines[0].score >= 200 && lines[0].score - lines[1].score >= 200

/** The first move, then further moves of the engine line only while they are captures or checks. */
private fun solutionLine(fen: String, pv: List<String>): String {
    val b = Board().apply { loadFromFen(fen) }
    val out = mutableListOf<String>()
    var reply = ""
    for ((i, u) in pv.take(7).withIndex()) {
        val m = b.legalMoves().find { uci(it) == u } ?: break
        val san = sanOf(b, m)
        if (i % 2 == 1) reply = san
        else {
            if (i > 0 && !('x' in san || '+' in san || '#' in san)) break
            if (i > 0) out.add(reply)
            out.add(san)
        }
        b.doMove(m)
    }
    return out.joinToString(" ")
}

class BoardView(ctx: Context) : View(ctx) {
    var board = Board(); var flipped = false; var pieces = true; var last: Move? = null
    var selected: Square? = null
    var arrow: Pair<Square, Square>? = null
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
        arrow?.let { (a, b) ->
            fun cx(q: Square) = (if (flipped) 7 - q.ordinal % 8 else q.ordinal % 8) * s + s / 2
            fun cy(q: Square) = (if (flipped) q.ordinal / 8 else 7 - q.ordinal / 8) * s + s / 2
            val x1 = cx(a); val y1 = cy(a); val x2 = cx(b); val y2 = cy(b)
            val angle = kotlin.math.atan2(y2 - y1, x2 - x1)
            val head = s * .42f
            p.style = Paint.Style.STROKE; p.strokeWidth = s * .16f; p.color = 0xB03A7BD5.toInt()
            c.drawLine(x1, y1, x2 - kotlin.math.cos(angle) * head * .8f, y2 - kotlin.math.sin(angle) * head * .8f, p)
            p.style = Paint.Style.FILL
            val tip = Path().apply {
                moveTo(x2, y2)
                lineTo(x2 - head * kotlin.math.cos(angle - .55f), y2 - head * kotlin.math.sin(angle - .55f))
                lineTo(x2 - head * kotlin.math.cos(angle + .55f), y2 - head * kotlin.math.sin(angle + .55f))
                close()
            }
            c.drawPath(tip, p)
        }
    }
}
