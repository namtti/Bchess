package com.bchess

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.Manifest
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.view.WindowManager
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
    private var pieces = true
    private var notation = true
    private var lang = 0
    private var pause = 1000L
    private var micOn = false
    private lateinit var micButton: Button
    private var rec: SpeechRecognizer? = null
    private val h = Handler(Looper.getMainLooper())
    private val loop = Runnable {
        if (!micOn) return@Runnable
        if (tts.isSpeaking || busy) schedule() else rec?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGS[lang].locale)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5))
    }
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

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) toggleMic() }
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
            .onSuccess { addTactics(it) }.onFailure { toast("Cannot read file") }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        lang = prefs.getInt("lang", 0); pause = prefs.getLong("pause", 1000L)
        tts = TextToSpeech(this) { tts.language = Locale.forLanguageTag(LANGS[lang].locale) }
        view = BoardView(this); info = TextView(this).apply { textSize = 16f; setPadding(8, 16, 8, 16) }
        view.onSquare = { tap(it) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 56, 16, 24); setBackgroundColor(0xFFF5F3EF.toInt()) }
        fun row(color: Long, vararg b: Pair<String, () -> Unit>) = LinearLayout(this).also { line ->
            for ((t, f) in b) line.addView(Button(this).apply {
                text = t; isAllCaps = false; textSize = 14f; maxLines = 1
                background = GradientDrawable().apply { setColor(color.toInt()); cornerRadius = 28f }
                elevation = 8f; stateListAnimator = null
                setOnClickListener { f() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(8, 8, 8, 12) })
            root.addView(line)
        }
        row(0xFFCDE8C4, "Play" to { if (!busy) newGame() }, "Train" to { if (!busy) { tts.stop(); training = true; loadTactic() } },
            "Show/Hide" to { visibility() })
        root.addView(view); root.addView(info)
        micButton = row(0xFFFFD59E, "🎤 Start speaking" to { toggleMic() }).getChildAt(0) as Button
        row(0xFFCFE3F5, "Repeat" to { say(last) }, "Position" to { sayPosition() }, "Undo" to { undo() })
        row(0xFFE6DAF2, "Tactics" to { editTactics() }, "Upload" to { picker.launch("*/*") }, "Skip" to { if (training && !busy) { tts.stop(); index++; loadTactic() } })
        row(0xFFE4E0D8, "Level" to { level() }, "Language" to { language() }, "Pause" to { pauses() })
        setContentView(ScrollView(this).apply { addView(root) })
        try { engine = Engine(this) } catch (e: Exception) { info.text = "Stockfish not found: ${e.message}" }
        render()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun schedule(ms: Long = 400) { h.removeCallbacks(loop); if (micOn) h.postDelayed(loop, ms) }

    private fun toggleMic() {
        if (!micOn) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0) return permission.launch(Manifest.permission.RECORD_AUDIO)
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return toast("Speech recognition not available")
            rec = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(object : RecognitionListener {
                override fun onResults(r: Bundle) { r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.let { heard(it) }; schedule() }
                override fun onError(e: Int) = schedule(800)
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            }) }
        }
        micOn = !micOn
        micButton.text = if (micOn) "⏹ Listening… tap to stop" else "🎤 Start speaking"
        if (micOn) { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); schedule(0) }
        else { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); h.removeCallbacks(loop); rec?.destroy(); rec = null }
    }

    override fun onStop() { if (micOn) toggleMic(); super.onStop() }

    private fun say(t: String, flush: Boolean = false) {
        last = t; rec?.cancel()
        tts.speak(t, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "b")
        schedule(800); render()
    }

    private fun sayPosition() {
        val parts = position(board, lang)
        rec?.cancel()
        for (x in parts) {
            tts.speak(x, TextToSpeech.QUEUE_ADD, null, "p")
            tts.playSilentUtterance(pause, TextToSpeech.QUEUE_ADD, "s")
        }
        last = parts.joinToString(", "); schedule(800); render()
    }

    private fun visibility() {
        val on = booleanArrayOf(pieces, notation)
        AlertDialog.Builder(this).setTitle("Show").setMultiChoiceItems(arrayOf("Pieces", "Notation and text"), on) { _, i, v ->
            if (i == 0) pieces = v else notation = v; render()
        }.setPositiveButton("OK", null).show()
    }

    private fun language() {
        AlertDialog.Builder(this).setTitle("Spoken language").setItems(arrayOf("English", "Deutsch", "Tiếng Việt")) { _, i ->
            lang = i; prefs.edit().putInt("lang", i).apply()
            if (tts.setLanguage(Locale.forLanguageTag(LANGS[i].locale)) < 0) toast("Please install this voice in the phone's text-to-speech settings")
        }.show()
    }

    private fun pauses() {
        val v = longArrayOf(500, 1000, 1500, 2000, 3000)
        AlertDialog.Builder(this).setTitle("Pause after each piece")
            .setItems(v.map { "${it / 1000.0} s" }.toTypedArray()) { _, i -> pause = v[i]; prefs.edit().putLong("pause", pause).apply() }.show()
    }

    private fun tap(sq: Square) {
        if (busy || (!training && (board.sideToMove != human || board.isMated || board.isDraw))) return
        val moves = board.legalMoves().filter { it.from == view.selected && it.to == sq }
        if (moves.isEmpty()) {
            val pc = board.getPiece(sq)
            view.selected = if (pc != Piece.NONE && pc.pieceSide == board.sideToMove) sq else null
            return
        }
        view.selected = null
        if (moves.size == 1) move(moves[0])
        else AlertDialog.Builder(this).setTitle("Promote to")
            .setItems(moves.map { NAMES[letter(it.promotion)]!! }.toTypedArray()) { _, i -> move(moves[i]) }.show()
    }

    private fun move(m: Move) {
        if (training) return answer(m)
        val san = play(m)
        say("${LANGS[lang].you} ${speakable(san, lang)}", true)
        if (!over()) engineMove()
    }

    private fun addTactics(text: String) {
        val found = mutableListOf<String>()
        val tag = Regex("""\[FEN "([^"]+)"]""")
        if ("[" in text) {
            for (game in text.split(Regex("(?m)^(?=\\[Event )"))) {
                val fen = tag.find(game)?.groupValues?.get(1) ?: continue
                var moves = game.replace(Regex("(?m)^\\[.*$"), " ").replace(Regex("\\{[^}]*\\}|;.*|\\$\\d+"), " ")
                while ('(' in moves) { val n = moves.replace(Regex("\\([^()]*\\)"), " "); if (n == moves) break; moves = n }
                moves = moves.replace(Regex("\\d+\\.+|1-0|0-1|1/2-1/2|\\*"), " ").trim().replace(Regex("\\s+"), " ")
                found.add("$fen | $moves")
            }
        } else found += text.lines().map { it.trim() }.filter { it.count { c -> c == '/' } >= 7 }
        if (found.isNotEmpty()) { prefs.edit().putString("t", (tactics() + found).joinToString("\n")).apply() }
        toast("${found.size} tactics added")
    }

    private fun render() {
        view.board = board; view.flipped = human == Side.BLACK && !training
        view.pieces = pieces; view.last = history.lastOrNull()
        val moves = MoveList(startFen).also { l -> history.forEach { l.add(it) } }.toSanArray()
        val head = if (training) "Tactic ${index + 1}" else "Play, level $skill"
        info.text = if (notation) "$head\n${moves.joinToString(" ")}\n$last" else head
        view.invalidate()
    }

    private fun reset(fen: String) { last = ""; view.selected = null; board = Board().apply { loadFromFen(fen) }; startFen = fen; history.clear() }

    private fun newGame() {
        AlertDialog.Builder(this).setTitle("Your color").setItems(arrayOf("White", "Black")) { _, i ->
            tts.stop(); training = false; human = if (i == 0) Side.WHITE else Side.BLACK
            reset(Board().fen); render()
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
        if (board.isMated) say(LANGS[lang].mate) else if (board.isDraw) say(LANGS[lang].draw) else return false
        return true
    }

    private fun engineMove() = think { m -> val san = play(m); say("${LANGS[lang].me} ${speakable(san, lang)}"); over() }

    private fun heard(options: List<String>) {
        if (busy) return
        val text = options.firstOrNull()?.lowercase() ?: return
        if (listOf("repeat", "wiederhol", "nhắc lại").any { it in text }) return say(last, true)
        if (listOf("position", "stellung", "thế cờ").any { it in text }) return sayPosition()
        if (!training && board.sideToMove != human) return
        val m = options.firstNotNullOfOrNull { parseMove(board, it, lang) } ?: return say(LANGS[lang].unclear)
        move(m)
    }

    private fun undo() {
        if (busy || training || history.size < 2) return
        repeat(2) { board.undoMove(); history.removeAt(history.lastIndex) }
        render()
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
        sayPosition()
    }

    private fun matches(m: Move, expected: String): Boolean {
        val san = MoveList(board.fen).also { it.add(m) }.toSanArray()[0]
        fun clean(x: String) = x.replace(Regex("[+#!?=x]"), "")
        return uci(m) == expected.lowercase() || clean(san) == clean(expected)
    }

    private fun answer(m: Move) {
        fun correct() {
            val mine = play(m); step++; say("${LANGS[lang].you} ${speakable(mine, lang)}", true)
            if (step >= solution.size) { say(LANGS[lang].right); index++; loadTactic(); return }
            val reply = board.legalMoves().find { matches(it, solution[step]) }
                ?: return say("Correct, but the stored line has an illegal reply")
            step++
            val san = play(reply); say("${LANGS[lang].right}. ${speakable(san, lang)}")
            if (step >= solution.size) { index++; loadTactic() }
        }
        if (solution.isEmpty()) think { best -> if (best == m) correct() else say(LANGS[lang].wrong, true) }
        else if (matches(m, solution[step])) correct() else say(LANGS[lang].wrong, true)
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

    override fun onDestroy() { rec?.destroy(); h.removeCallbacksAndMessages(null); tts.shutdown(); engine?.close(); io.shutdownNow(); super.onDestroy() }
}
