package com.bchess

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.github.bhlangonijr.chesslib.Piece
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val SIZE = 320

/** Order of the model's 13 classes. */
private val CLASSES = listOf(Piece.NONE, Piece.WHITE_PAWN, Piece.WHITE_KNIGHT, Piece.WHITE_BISHOP, Piece.WHITE_ROOK, Piece.WHITE_QUEEN, Piece.WHITE_KING,
    Piece.BLACK_PAWN, Piece.BLACK_KNIGHT, Piece.BLACK_BISHOP, Piece.BLACK_ROOK, Piece.BLACK_QUEEN, Piece.BLACK_KING)

class Reading(val placement: Placement, val unsure: Set<Int>)

/**
 * Turns 64 x 13 probabilities (squares from a8 to h1) into a position that respects the rules:
 * one king each, no pawns on the first or last rank, at most 8 pawns and 16 pieces a side.
 */
fun decode(probs: FloatArray): Reading {
    fun square(i: Int) = (7 - i / 8) * 8 + i % 8
    fun pr(i: Int, c: Int) = probs[i * 13 + c]
    fun allowed(i: Int, c: Int) = !((c == 1 || c == 7) && (i < 8 || i >= 56))
    val pick = IntArray(64) { i -> (0..12).filter { allowed(i, it) && it != 6 && it != 12 }.maxByOrNull { pr(i, it) }!! }
    val whiteKing = (0..63).maxByOrNull { pr(it, 6) }!!
    val blackKing = (0..63).filter { it != whiteKing }.maxByOrNull { pr(it, 12) }!!
    pick[whiteKing] = 6; pick[blackKing] = 12
    fun drop(classes: IntRange, limit: Int) {
        val held = (0..63).filter { pick[it] in classes }.sortedByDescending { pr(it, pick[it]) }
        for (i in held.drop(limit)) pick[i] = 0
    }
    drop(1..1, 8); drop(7..7, 8); drop(1..5, 15); drop(7..11, 15)
    val out = emptyPlacement()
    val unsure = mutableSetOf<Int>()
    for (i in 0..63) {
        out[square(i)] = CLASSES[pick[i]]
        if (pr(i, pick[i]) < 0.8f) unsure.add(square(i))
    }
    return Reading(out, unsure)
}

/** On-device recognition; nothing leaves the phone. */
class Recognizer(context: Context) {
    private val net: Interpreter

    init {
        val bytes = context.assets.open("pieces.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        model.put(bytes); model.rewind()
        net = Interpreter(model, Interpreter.Options().setNumThreads(4))
    }

    private class Run(val probs: FloatArray, val positions: FloatArray?) {
        val confidence = (0..63).sumOf { i -> (0..12).maxOf { probs[i * 13 + it] }.toDouble() } / 64
    }

    /** `area` of the photo is stretched to the square the model expects; parts outside the photo stay black. */
    private fun run(photo: Bitmap, area: RectF): Run {
        val square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(square).apply {
            drawColor(Color.BLACK)
            scale(SIZE / area.width(), SIZE / area.height())
            translate(-area.left, -area.top)
            drawBitmap(photo, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        check(net.getInputTensor(0).dataType() == DataType.UINT8) { "Unexpected model input" }
        val input = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder())
        square.copyPixelsToBuffer(input); input.rewind()
        val outputs = mutableMapOf<Int, Any>()
        for (i in 0 until net.outputTensorCount) outputs[i] = ByteBuffer.allocateDirect(net.getOutputTensor(i).numBytes()).order(ByteOrder.nativeOrder())
        net.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)
        fun floats(size: Int): FloatArray? = (0 until net.outputTensorCount).firstOrNull { net.getOutputTensor(it).numElements() == size }?.let {
            val buffer = outputs[it] as ByteBuffer
            buffer.rewind()
            FloatArray(size).also { a -> buffer.asFloatBuffer().get(a) }
        }
        return Run(floats(64 * 13) ?: error("Unexpected model output"), floats(64 * 3))
    }

    /** The area around the board, from where the model saw the 64 squares. */
    private fun boardArea(positions: FloatArray, width: Int, height: Int): RectF? {
        val xs = FloatArray(64) { positions[it * 3] }.also { it.sort() }
        val ys = FloatArray(64) { positions[it * 3 + 1] }.also { it.sort() }
        val left = xs[1] * width; val right = xs[62] * width
        val top = ys[1] * height; val bottom = ys[62] * height
        val w = right - left; val h = bottom - top
        if (w < width * .2f || h < height * .1f || w > width * 1.2f) return null
        // square centres cover 7 of 8 squares; extra room on top for the tall pieces at the back
        return RectF(left - w * .17f, top - w * .3f, right + w * .17f, bottom + h * .17f)
    }

    /** First find the board in the whole photo, then read it again close up. */
    fun read(photo: Bitmap): Reading {
        val whole = run(photo, RectF(0f, 0f, photo.width.toFloat(), photo.height.toFloat()))
        val close = whole.positions?.let { boardArea(it, photo.width, photo.height) }?.let { run(photo, it) }
        return decode((if (close != null && close.confidence > whole.confidence - .03) close else whole).probs)
    }

    fun close() = net.close()
}
