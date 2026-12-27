package com.bchess

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.github.bhlangonijr.chesslib.*
import com.github.bhlangonijr.chesslib.move.Move
import com.github.bhlangonijr.chesslib.move.MoveList
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var tts: TextToSpeech
    private lateinit var view: BoardView
    private lateinit var info: TextView
    private val io = Executors.newSingleThreadExecutor()
    private var engine: Engine? = null
    private var board = Board()
    private var startFen = board.fen
    private val history = mutableListOf<Move>()
    private var training = false
    private var show = true
    private var busy = false
    private var human = Side.WHITE
    private var skill = 5
    private var index = 0
    private var solution = listOf<String>()
    private var step = 0
    private var last = ""
    private val prefs by lazy { getSharedPreferences("bchess", MODE_PRIVATE) }
    private val samples = "6k1/5ppp/8/8/8/8/5PPP/4R1K1 w - - 0 1 | Re8#\n" +
        "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4 | Qxf7#"

    private val mic = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.let { heard(it) }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        tts = TextToSpeech(this) { tts.language = Locale.US }
        view = BoardView(this); info = TextView(this).apply { textSize = 16f; setPadding(0, 16, 0, 16) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 48, 24, 24) }
        fun row(vararg b: Pair<String, () -> Unit>) = root.addView(LinearLayout(this).apply {
            for ((t, f) in b) addView(Button(context).apply { text = t; setOnClickListener { f() } }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        row("Play" to { if (!busy) newGame() }, "Train" to { if (!busy) { training = true; loadTactic() } },
            "Show/Hide" to { show = !show; render() })
        root.addView(view); root.addView(info)
        row("Repeat" to { say(last) }, "Position" to { say(position(board)) }, "Undo" to { undo() })
        row("Level" to { level() }, "Tactics" to { editTactics() }, "Skip" to { if (training && !busy) { index++; loadTactic() } })
        val input = EditText(this).apply { hint = "Or type a move, e.g. Nf3"; isSingleLine = true }
        root.addView(input)
        row("Send" to { heard(listOf(input.text.toString())); input.setText("") })
        row("🎤 SPEAK" to { listen() })
        setContentView(ScrollView(this).apply { addView(root) })
        try { engine = Engine(this) } catch (e: Exception) { info.text = "Stockfish not found: ${e.message}" }
        render()
    }

    private fun listen() {
        tts.stop()
        try {
            mic.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5))
        } catch (e: Exception) { say("Speech recognition is not available") }
    }

    private fun say(t: String) { last = t; tts.speak(t, TextToSpeech.QUEUE_ADD, null, "b"); render() }

    private fun render() {
        view.board = board; view.flipped = human == Side.BLACK && !training
        view.visibility = if (show) View.VISIBLE else View.GONE
        val moves = MoveList(startFen).also { l -> history.forEach { l.add(it) } }.toSanArray()
        val head = if (training) "Tactic ${index + 1}" else "Play, level $skill"
        info.text = if (show) "$head\n${moves.joinToString(" ")}\n$last" else "$head (blindfold)"
        view.invalidate()
    }

    private fun reset(fen: String) { board = Board().apply { loadFromFen(fen) }; startFen = fen; history.clear() }

    private fun newGame() {
        AlertDialog.Builder(this).setTitle("Your color").setItems(arrayOf("White", "Black")) { _, i ->
            training = false; human = if (i == 0) Side.WHITE else Side.BLACK
            reset(Board().fen); say("New game")
            if (human == Side.BLACK) engineMove()
        }.show()
    }

    private fun play(m: Move): String {
        board.doMove(m); history.add(m)
        return MoveList(startFen).also { l -> history.forEach { l.add(it) } }.toSanArray().last()
    }

    private fun think(done: (Move) -> Unit) {
        val e = engine ?: return say("Engine not available")
        val fen = board.fen; val lv = if (training) 20 else skill
        busy = true
        io.execute {
            val best = runCatching { e.best(fen, lv) }.getOrNull()
            runOnUiThread { busy = false; board.legalMoves().find { uci(it) == best }?.let(done) ?: say("Engine error") }
        }
    }

    private fun over(): Boolean {
        if (board.isMated) say("Checkmate. Game over") else if (board.isDraw) say("Draw") else return false
        return true
    }

    private fun engineMove() = think { m -> say(speakable(play(m))); over() }

    private fun heard(options: List<String>) {
        if (busy) return
        val text = options.firstOrNull()?.lowercase() ?: return
        when {
            "repeat" in text -> return say(last)
            "position" in text -> return say(position(board))
        }
        val m = options.firstNotNullOfOrNull { parseMove(board, it) }
            ?: return say("I heard $text. Illegal or unclear, please try again")
        if (training) answer(m)
        else if (board.sideToMove == human && !over()) { play(m); render(); if (!over()) engineMove() }
    }

    private fun undo() {
        if (busy || training || history.size < 2) return
        repeat(2) { board.undoMove(); history.removeAt(history.lastIndex) }
        say("Move taken back")
    }

    private fun tactics() = prefs.getString("t", samples)!!.lines().filter { it.isNotBlank() }

    private fun loadTactic() {
        val all = tactics()
        if (all.isEmpty()) return say("No tactics. Please add one")
        index %= all.size
        val parts = all[index].split("|")
        try { reset(parts[0].trim()) } catch (e: Exception) { index++; return say("Invalid tactic, press skip") }
        solution = parts.getOrNull(1)?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()
        step = 0
        say(position(board))
    }

    private fun matches(m: Move, expected: String): Boolean {
        val san = MoveList(board.fen).also { it.add(m) }.toSanArray()[0]
        fun clean(x: String) = x.replace(Regex("[+#!?=x]"), "")
        return uci(m) == expected.lowercase() || clean(san) == clean(expected)
    }

    private fun answer(m: Move) {
        fun correct() {
            play(m); step++
            if (step >= solution.size) { say("Correct!"); index++; loadTactic(); return }
            val reply = board.legalMoves().find { matches(it, solution[step]) }
                ?: return say("Correct, but the stored line has an illegal reply")
            step++
            say("Correct. Opponent plays ${speakable(play(reply))}")
            if (step >= solution.size) { index++; loadTactic() }
        }
        if (solution.isEmpty()) think { best -> if (best == m) correct() else say("Wrong, try again") }
        else if (matches(m, solution[step])) correct() else say("Wrong, try again")
    }

    private fun level() {
        val levels = intArrayOf(0, 5, 10, 15, 20)
        AlertDialog.Builder(this).setTitle("Engine level")
            .setItems(levels.map { "$it" }.toTypedArray()) { _, i -> skill = levels[i]; render() }.show()
    }

    private fun editTactics() {
        val box = EditText(this).apply { setText(tactics().joinToString("\n")); minLines = 6 }
        AlertDialog.Builder(this).setTitle("One per line: FEN | solution").setView(box)
            .setPositiveButton("Save") { _, _ -> prefs.edit().putString("t", box.text.toString()).apply(); index = 0 }
            .setNegativeButton("Cancel", null).show()
    }

    override fun onDestroy() { tts.shutdown(); engine?.close(); io.shutdownNow(); super.onDestroy() }
}
