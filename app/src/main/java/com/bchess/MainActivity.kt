package com.bchess

import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.Manifest
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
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
import java.io.File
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
        if (tts.isSpeaking || busy) schedule() else rec?.startListening(listenIntent())
    }
    private var busy = false
    private var human = Side.WHITE
    private var skill = 5
    private var index = 0
    private var solution = listOf<String>()
    private var step = 0
    private var last = ""
    private var heardText = ""
    private var current = ""
    private var pending: Move? = null
    @Volatile private var stopImport = false
    private val prefs by lazy { getSharedPreferences("bchess", MODE_PRIVATE) }
    private val samples = "6k1/5ppp/8/8/8/8/5PPP/4R1K1 w - - 0 1 | Re8#\n" +
        "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4 | Qxf7#"

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) toggleMic() }
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
            .onSuccess { importFile(it) }.onFailure { toast("Cannot read file") }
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
        row(0xFFE6DAF2, "Tactics" to { if (!busy) showTactics() }, "Upload" to { if (!busy) picker.launch("*/*") }, "Skip" to { if (training && !busy) { tts.stop(); index++; loadTactic() } })
        row(0xFFE4E0D8, "Level" to { level() }, "Language" to { language() }, "Pause" to { pauses() })
        setContentView(ScrollView(this).apply { addView(root) })
        try { engine = Engine(File(applicationInfo.nativeLibraryDir, "libstockfish.so").path) } catch (e: Exception) { info.text = "Stockfish not found: ${e.message}" }
        render()
    }

    private fun listenIntent(): Intent {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGS[lang].locale)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 10)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        if (Build.VERSION.SDK_INT >= 33) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, expectedPhrases(board, lang))
        return i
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
        view.selected = null; pending = null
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

    private fun render() {
        view.board = board; view.flipped = human == Side.BLACK && !training
        view.pieces = pieces; view.last = history.lastOrNull()
        val moves = MoveList(startFen).also { l -> history.forEach { l.add(it) } }.toSanArray()
        val head = if (training) "Tactic ${index + 1}" else "Play, level $skill"
        val ears = if (heardText.isEmpty()) "" else "\nHeard: $heardText"
        info.text = if (notation) "$head\n${moves.joinToString(" ")}\n$last$ears" else head + ears
        view.invalidate()
    }

    private fun reset(fen: String) { last = ""; heardText = ""; pending = null; view.selected = null; board = Board().apply { loadFromFen(fen) }; startFen = fen; history.clear() }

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
        heardText = text; render()
        val waiting = pending
        pending = null
        if (waiting != null) {
            val said = text.split(" ")
            if (said.any { it in listOf("yes", "yeah", "yep", "correct", "ja", "richtig", "đúng", "phải", "vâng") }) return move(waiting)
            if (said.any { it in listOf("no", "nope", "nein", "không", "sai") }) return say(LANGS[lang].unclear, true)
        }
        options.firstNotNullOfOrNull { parseMove(board, it, lang) }?.let { return move(it) }
        val guess = guessMove(board, options, lang) ?: return say(LANGS[lang].unclear)
        pending = guess
        val ask = if (lang == 1) "Meinst du" else if (lang == 2) "Có phải là" else "Did you mean"
        say("$ask ${speakable(sanOf(board, guess), lang)}?", true)
    }

    private fun undo() {
        if (busy || training || history.size < 2) return
        repeat(2) { board.undoMove(); history.removeAt(history.lastIndex) }
        render()
    }

    private fun tactics() = prefs.getString("t", samples)!!.lines().filter { it.isNotBlank() }

    private fun solved() = prefs.getStringSet("solved", emptySet())!!

    private fun loadTactic() {
        val all = tactics()
        if (all.isEmpty()) return say("No tactics. Please add one")
        index %= all.size
        current = all[index]
        val parts = current.split("|")
        try { reset(parts[0].trim()) } catch (e: Exception) { index++; return say("Invalid tactic, press skip") }
        solution = parts.getOrNull(1)?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()
        step = 0
        sayPosition()
    }

    private fun matches(m: Move, expected: String) =
        uci(m) == expected.lowercase() || cleanSan(sanOf(board, m)) == cleanSan(expected)

    private fun finished() {
        prefs.edit().putStringSet("solved", solved() + current).apply()
        index++; loadTactic()
    }

    private fun correct(m: Move) {
        val mine = play(m); step++
        say("${LANGS[lang].you} ${speakable(mine, lang)}", true)
        if (step >= solution.size || board.isMated || board.isDraw) { say(LANGS[lang].right); return finished() }
        val reply = board.legalMoves().find { matches(it, solution[step]) }
            ?: return say("Correct, but the stored line has an illegal reply")
        step++
        val san = play(reply); say("${LANGS[lang].right}. ${speakable(san, lang)}")
        if (step >= solution.size) finished()
    }

    private fun answer(m: Move) {
        if (step < solution.size && matches(m, solution[step])) return correct(m)
        val e = engine
        if (e == null) return say(LANGS[lang].wrong, true)
        // A move that is not in the stored line is still accepted if Stockfish rates it as good as the best one.
        val fen = board.fen
        busy = true
        io.execute {
            val result = runCatching {
                val top = e.analyze(fen, 1500).first()
                val mine = e.analyze(fen, 1500, 1, uci(m)).first()
                val good = if (top.score > 90000) mine.score > 90000 else mine.score >= top.score - 50
                Pair(good, mine.pv)
            }.getOrNull()
            runOnUiThread {
                busy = false
                when {
                    result == null -> say("Engine error")
                    !result.first -> say(LANGS[lang].wrong, true)
                    else -> {
                        val left = (solution.size - step).coerceIn(1, result.second.size)
                        solution = solution.take(step) + result.second.take(if (left % 2 == 0) left - 1 else left)
                        correct(m)
                    }
                }
            }
        }
    }

    private fun showTactics() {
        val all = tactics()
        val done = solved()
        val names = all.mapIndexed { i, line ->
            val parts = line.split("|")
            val side = if (parts[0].trim().split(" ").getOrNull(1) == "b") "Black" else "White"
            val label = parts.getOrNull(2)?.trim() ?: ""
            "${if (line in done) "✓ " else ""}${i + 1}. $side to move" + if (label.isEmpty()) "" else "\n$label"
        }
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).apply {
                    setBackgroundColor(if (all[position] in done) 0xFFA5D6A7.toInt() else Color.TRANSPARENT)
                }
        }
        AlertDialog.Builder(this).setTitle("Tactics: ${all.count { it in done }} of ${all.size} solved")
            .setAdapter(adapter) { _, i -> tts.stop(); training = true; index = i; loadTactic() }
            .setPositiveButton("Close", null)
            .setNeutralButton("Edit") { _, _ -> editTactics() }
            .setNegativeButton("Reset green") { _, _ -> prefs.edit().remove("solved").apply() }
            .show()
    }

    private fun save(lines: List<String>) = prefs.edit().putString("t", lines.joinToString("\n")).apply()

    /** PGN with [FEN] puzzles is taken as it is; complete games are searched for tactics by Stockfish. */
    private fun importFile(text: String) {
        val pgn = text.replace("\uFEFF", "").replace("\r", "")
        if (!Regex("(?m)^\\[|^\\s*1\\.").containsMatchIn(pgn)) {
            return finishImport(pgn.lines().map { it.trim() }.filter { it.count { c -> c == '/' } >= 7 })
        }
        val games = pgn.split(Regex("(?m)^(?=\\[Event )")).filter { it.isNotBlank() }
        busy = true; stopImport = false
        val dialog = AlertDialog.Builder(this).setTitle("Searching for tactics").setMessage("Starting…")
            .setCancelable(false).setNegativeButton("Stop") { _, _ -> stopImport = true }.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        io.execute {
            val found = mutableListOf<String>()
            var failed = 0
            for ((g, game) in games.withIndex()) {
                if (stopImport) break
                runCatching {
                    scanGame(engine, game, found, { stopImport }) { move ->
                        runOnUiThread { dialog.setMessage("Game ${g + 1} of ${games.size}, move $move\nFound: ${found.size}") }
                    }
                }.onFailure { failed++ }
            }
            runOnUiThread {
                busy = false; dialog.dismiss(); finishImport(found)
                if (failed > 0) toast("$failed games could not be read")
            }
        }
    }

    private fun finishImport(found: List<String>) {
        val old = tactics()
        val positions = old.map { it.substringBefore("|").trim() }.toMutableSet()
        val added = found.filter { positions.add(it.substringBefore("|").trim()) }
        if (added.isNotEmpty()) save(old + added)
        toast("${added.size} tactics added")
        if (added.isNotEmpty()) showTactics()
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
