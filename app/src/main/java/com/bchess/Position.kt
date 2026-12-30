package com.bchess

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.github.bhlangonijr.chesslib.*

/** A set of pieces that need not be a legal position. Index 0 is a1, 63 is h8. */
typealias Placement = Array<Piece>

fun emptyPlacement(): Placement = Array(64) { Piece.NONE }

private const val LETTERS = "KQRBNPkqrbnp"
private val PIECES = listOf(Piece.WHITE_KING, Piece.WHITE_QUEEN, Piece.WHITE_ROOK, Piece.WHITE_BISHOP, Piece.WHITE_KNIGHT, Piece.WHITE_PAWN,
    Piece.BLACK_KING, Piece.BLACK_QUEEN, Piece.BLACK_ROOK, Piece.BLACK_BISHOP, Piece.BLACK_KNIGHT, Piece.BLACK_PAWN)

fun placementOf(fen: String): Placement {
    val out = emptyPlacement()
    fen.substringBefore(' ').split("/").take(8).forEachIndexed { row, line ->
        var file = 0
        for (c in line) {
            if (c.isDigit()) file += c - '0'
            else if (file < 8 && c in LETTERS) out[(7 - row) * 8 + file++] = PIECES[LETTERS.indexOf(c)]
        }
    }
    return out
}

private fun field(p: Placement) = (7 downTo 0).joinToString("/") { r ->
    var empty = 0
    val line = StringBuilder()
    for (f in 0..7) {
        val pc = p[r * 8 + f]
        if (pc == Piece.NONE) empty++ else {
            if (empty > 0) line.append(empty)
            empty = 0; line.append(LETTERS[PIECES.indexOf(pc)])
        }
    }
    if (empty > 0) line.append(empty)
    line.toString()
}

/** Castling is allowed when king and rook still stand on their first squares. */
fun fenOf(p: Placement, blackToMove: Boolean): String {
    var castle = ""
    if (p[4] == Piece.WHITE_KING) { if (p[7] == Piece.WHITE_ROOK) castle += "K"; if (p[0] == Piece.WHITE_ROOK) castle += "Q" }
    if (p[60] == Piece.BLACK_KING) { if (p[63] == Piece.BLACK_ROOK) castle += "k"; if (p[56] == Piece.BLACK_ROOK) castle += "q" }
    return "${field(p)} ${if (blackToMove) "b" else "w"} ${castle.ifEmpty { "-" }} - 0 1"
}

/** null when the position can be played. */
fun problemWith(p: Placement, blackToMove: Boolean): String? {
    if (p.count { it == Piece.WHITE_KING } != 1 || p.count { it == Piece.BLACK_KING } != 1) return "Each side needs exactly one king"
    if ((0..63).any { (it < 8 || it > 55) && (p[it] == Piece.WHITE_PAWN || p[it] == Piece.BLACK_PAWN) }) return "A pawn is on the first or last rank"
    val other = Board().apply { loadFromFen(fenOf(p, !blackToMove)) }
    if (other.isKingAttacked) return "The side that is not to move is in check"
    return null
}

/** Board on which pieces are placed freely: choose a piece below the board, then tap squares. */
class EditorView(ctx: Context) : View(ctx) {
    var placement = emptyPlacement()
    var chosen = Piece.WHITE_KING
    var wrong = setOf<Int>()
    var unsure = setOf<Int>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s * 10 / 8 + s / 40) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_UP) return true
        val s = width / 8f
        if (e.y < width) {
            val i = (7 - (e.y / s).toInt().coerceIn(0, 7)) * 8 + (e.x / s).toInt().coerceIn(0, 7)
            placement[i] = if (placement[i] == chosen) Piece.NONE else chosen
            wrong = wrong - i; unsure = unsure - i
        } else {
            val row = ((e.y - width - width / 40) / s).toInt().coerceIn(0, 1)
            val col = (e.x / s).toInt().coerceIn(0, 7)
            if (col < 6) chosen = PIECES[row * 6 + col] else chosen = Piece.NONE
        }
        invalidate()
        return true
    }

    private fun piece(c: Canvas, pc: Piece, x: Float, y: Float, s: Float) {
        val g = "♚♛♜♝♞♟"[PIECES.indexOf(pc) % 6].toString() + "\uFE0E"
        p.textSize = s * .82f; p.textAlign = Paint.Align.CENTER
        p.style = Paint.Style.FILL; p.color = if (PIECES.indexOf(pc) < 6) Color.WHITE else Color.BLACK
        c.drawText(g, x + s / 2, y + s * .8f, p)
        if (PIECES.indexOf(pc) < 6) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Color.BLACK
            c.drawText(g, x + s / 2, y + s * .8f, p); p.style = Paint.Style.FILL
        }
    }

    override fun onDraw(c: Canvas) {
        val s = width / 8f
        for (r in 0..7) for (f in 0..7) {
            val x = f * s; val y = (7 - r) * s; val i = r * 8 + f
            p.style = Paint.Style.FILL
            p.color = (if ((r + f) % 2 == 0) 0xFFB58863 else 0xFFF0D9B5).toInt()
            c.drawRect(x, y, x + s, y + s, p)
            if (i in wrong) { p.color = 0xAAD32F2F.toInt(); c.drawRect(x, y, x + s, y + s, p) }
            if (i in unsure) { p.color = 0x99FFC107.toInt(); c.drawRect(x, y, x + s, y + s, p) }
            p.color = 0xFF6B4A32.toInt(); p.textSize = s * .22f; p.textAlign = Paint.Align.LEFT
            if (f == 0) c.drawText("${r + 1}", x + 3, y + s * .24f, p)
            p.textAlign = Paint.Align.RIGHT
            if (r == 0) c.drawText("${"abcdefgh"[f]}", x + s - 3, y + s - 4, p)
            if (placement[i] != Piece.NONE) piece(c, placement[i], x, y, s)
        }
        // palette: two rows of pieces, the cross removes a piece
        val top = width + width / 40f
        for (k in 0..12) {
            val x = if (k == 12) 6 * s else (k % 6) * s
            val y = top + if (k == 12) 0f else (k / 6) * s
            val pc = if (k == 12) Piece.NONE else PIECES[k]
            p.style = Paint.Style.FILL; p.color = if (pc == chosen) Palette.green else 0xFF8D93A0.toInt()
            c.drawRoundRect(x + 3, y + 3, x + s - 3, y + s - 3, 14f, 14f, p)
            if (pc != Piece.NONE) piece(c, pc, x, y, s)
            else { p.color = Color.WHITE; p.textSize = s * .6f; p.textAlign = Paint.Align.CENTER; c.drawText("✕", x + s / 2, y + s * .72f, p) }
        }
    }
}
