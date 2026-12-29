package com.bchess

import android.app.Activity
import android.view.View
import android.widget.TextView
import com.github.bhlangonijr.chesslib.*
import com.github.bhlangonijr.chesslib.move.Move
import java.io.File
import java.util.concurrent.Executors

/** Free analysis board with Stockfish at full strength and three lines, as on lichess. */
class Analysis(private val activity: Activity, private val startFen: String, played: List<Move>, flip: Boolean, private val onClose: () -> Unit) {
    private val moves = played.toMutableList()
    private var at = moves.size
    private val board = BoardView(activity).apply { flipped = flip }
    private val score: TextView = activity.label("", 26f)
    private val lines: TextView = activity.label("", 15f)
    private val history: TextView = activity.label("", 14f, Palette.dim)
    private val io = Executors.newSingleThreadExecutor()
    private val lock = Any()
    @Volatile private var generation = 0
    private var engine: Engine? = null
    private var best: Move? = null

    fun show() {
        val a = activity
        val root = a.column()
        root.addView(a.header("Analysis", { close() }))
        root.addView(score); root.addView(board); root.addView(lines)
        root.addView(a.row(a.button("⏮") { go(0) }, a.button("◀") { go(at - 1) }, a.button("▶") { go(at + 1) }, a.button("⏭") { go(moves.size) }))
        root.addView(a.row(a.button("⇅ Flip") { board.flipped = !board.flipped; board.invalidate() },
            a.button("★ Play best move", Palette.blue) { best?.let { play(it) } }))
        root.addView(history)
        a.setContentView(a.page(root))
        engine = runCatching { Engine(File(a.applicationInfo.nativeLibraryDir, "libstockfish.so").path) }.getOrNull()
        board.onSquare = { tap(it) }
        go(at)
    }

    fun close() { release(); onClose() }

    fun release() {
        synchronized(lock) { generation++; engine?.stop() }
        io.shutdown(); engine?.close(); engine = null
    }

    private fun tap(square: Square) {
        val found = board.board.legalMoves().filter { it.from == board.selected && it.to == square }
        if (found.isEmpty()) {
            val piece = board.board.getPiece(square)
            board.selected = if (piece != Piece.NONE && piece.pieceSide == board.board.sideToMove) square else null
        } else play(found.firstOrNull { it.promotion == Piece.NONE || letter(it.promotion) == 'Q' } ?: found[0])
    }

    private fun play(m: Move) {
        while (moves.size > at) moves.removeAt(moves.lastIndex)
        moves.add(m); go(moves.size)
    }

    private fun go(target: Int) {
        at = target.coerceIn(0, moves.size)
        val position = Board().apply { loadFromFen(startFen) }
        val sans = mutableListOf<String>()
        for ((i, m) in moves.withIndex()) {
            val san = sanOf(position, m)
            sans.add(if (i == at - 1) "[$san]" else san)
            position.doMove(m)
        }
        val shown = Board().apply { loadFromFen(startFen) }
        moves.take(at).forEach { shown.doMove(it) }
        board.board = shown; board.selected = null; board.last = moves.getOrNull(at - 1); board.arrow = null; best = null
        board.invalidate()
        history.text = sans.joinToString(" ")
        analyse(shown.fen, shown)
    }

    private fun analyse(fen: String, position: Board) {
        val e = engine
        if (e == null) { score.text = "Engine not available"; return }
        lines.text = ""
        val mine = synchronized(lock) { e.stop(); ++generation }
        if (position.isMated) { score.text = "Checkmate"; return }
        if (position.isDraw) { score.text = "Draw"; return }
        score.text = "…"
        io.execute {
            synchronized(lock) { if (mine != generation) return@execute; e.start(fen) }
            runCatching { e.read { depth, found -> activity.runOnUiThread { if (mine == generation) showLines(fen, depth, found) } } }
        }
    }

    /** Score seen from White. */
    private fun value(line: Line, blackToMove: Boolean): String {
        val s = if (blackToMove) -line.score else line.score
        return if (kotlin.math.abs(s) > 90000) (if (s > 0) "+M" else "-M") + (100000 - kotlin.math.abs(s))
        else (if (s > 0) "+" else "") + String.format("%.2f", s / 100.0)
    }

    private fun showLines(fen: String, depth: Int, found: List<Line>) {
        val black = fen.split(" ")[1] == "b"
        score.text = "${value(found[0], black)}   depth $depth"
        lines.text = found.joinToString("\n\n") { line ->
            val b = Board().apply { loadFromFen(fen) }
            val sans = mutableListOf<String>()
            for (u in line.pv.take(8)) {
                val m = b.legalMoves().find { uci(it) == u } ?: break
                sans.add(sanOf(b, m)); b.doMove(m)
            }
            "${value(line, black)}   ${sans.joinToString(" ")}"
        }
        best = board.board.legalMoves().find { uci(it) == found[0].pv.firstOrNull() }
        board.arrow = best?.let { it.from to it.to }
        board.invalidate()
    }
}
