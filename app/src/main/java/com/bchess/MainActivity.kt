package com.bchess

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.graphics.Rect
import android.content.res.ColorStateList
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

const val HOME = 0
const val PLAY = 1
const val TRAIN = 2
const val SOLVE = 3
const val ANALYSE = 4
const val TEST = 5
const val EDITOR = 6
const val GAME = 7

class MainActivity : ComponentActivity() {
    lateinit var tts: TextToSpeech
    lateinit var view: BoardView
    lateinit var info: TextView
    val io = Executors.newSingleThreadExecutor()
    var engine: Engine? = null
    var board = Board()
    var startFen = board.fen
    val history = mutableListOf<Move>()
    var training = false
    var pieces = true
    var notation = true
    var lang = 0
    var pause = 1000L
    var micOn = false
    lateinit var micButton: Button
    var rec: SpeechRecognizer? = null
    val h = Handler(Looper.getMainLooper())
    val loop = Runnable {
        if (!micOn) return@Runnable
        if (tts.isSpeaking || busy) schedule() else rec?.startListening(listenIntent())
    }
    var busy = false
    var human = Side.WHITE
    var skill = 5
    var index = 0
    var solution = listOf<String>()
    var step = 0
    var last = ""
    var heardText = ""
    var current = ""
    var pending: Move? = null
    @Volatile var stopImport = false
    val prefs by lazy { getSharedPreferences("bchess", MODE_PRIVATE) }
    val store by lazy { TacticStore(prefs) }
    var screen = HOME
    var session = 0
    var analysis: Analysis? = null
    var title2: TextView? = null
    var strip: LinearLayout? = null
    var openGroup: String? = null
    var removedGroup = ""
    val games by lazy { GameStore(prefs) }
    var trainTab = 0
    var gameIndex = 0
    var gameAt = 0
    var testList = listOf<String>()
    var testAt = 0
    var testReread: () -> Unit = {}
    var testDialog: AlertDialog? = null
    var shot: Uri? = null
    var recognizer: Recognizer? = null

    val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photoReady(shot ?: prefs.getString("shot", null)?.let { Uri.parse(it) }) }
    val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> photoReady(uri) }

    fun photoReady(uri: Uri?) {
        if (uri == null) return
        val photo = runCatching { loadPhoto(this, uri) }.getOrNull() ?: return toast("Cannot read the photo")
        if (prefs.getString("photoFor", "board") == "board") showEditor(photo) else showNotation(photo)
    }

    val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) toggleMic() }
    val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
            .onSuccess { if (trainTab == 1) importGames(it) else importFile(it) }.onFailure { toast("Cannot read file") }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        lang = prefs.getInt("lang", 0); pause = prefs.getLong("pause", 1000L); skill = prefs.getInt("skill", 5)
        tts = TextToSpeech(this) { tts.language = Locale.forLanguageTag(LANGS[lang].locale) }
        window.statusBarColor = Palette.bg
        try { engine = Engine(File(applicationInfo.nativeLibraryDir, "libstockfish.so").path) } catch (e: Exception) { toast("Stockfish not found: ${e.message}") }
        showHome()
    }

    /** Leaving a game or a tactic: stop talking, listening and pending engine answers. */
    fun leave() {
        session++; busy = false; pending = null
        if (micOn) toggleMic()
        testDialog?.dismiss(); testDialog = null
        tts.stop()
    }

    fun showHome() {
        leave(); screen = HOME
        val root = column()
        val menu = menuButton()
        root.addView(LinearLayout(this).apply { gravity = Gravity.END; addView(menu, LinearLayout.LayoutParams(dp(56), -2)) })
        root.addView(ImageView(this).apply { setImageResource(R.drawable.logo) },
            LinearLayout.LayoutParams(dp(220), dp(220)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) })
        root.addView(label("Bchess", 36f).apply { gravity = Gravity.CENTER })
        root.addView(label("Blindfold chess", 15f, Palette.dim).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(32)) })
        root.addView(row(button("▶  Play", Palette.green, 20f) { chooseGame() }))
        root.addView(row(button("◎  Train", Palette.blue, 20f) { showTrain() }))
        root.addView(row(button("🔍  Analysis", Palette.card, 16f) { analyse(Board().fen, emptyList(), false) }))
        setContentView(page(root))
    }

    fun chooseGame() {
        val box = column().apply { setPadding(dp(24), dp(8), dp(24), 0) }
        fun choices(names: List<String>, selected: Int) = RadioGroup(this).apply {
            names.forEachIndexed { i, n -> addView(RadioButton(context).apply { text = n; id = 100 + i; isChecked = i == selected }) }
        }
        val levels = intArrayOf(0, 5, 10, 15, 20)
        val color = choices(listOf("White", "Black"), 0)
        val strength = choices(listOf("Beginner", "Easy", "Medium", "Hard", "Maximum"), levels.indexOf(skill).coerceAtLeast(0))
        box.addView(label("Your colour", 14f, Palette.dim)); box.addView(color)
        box.addView(label("Computer level", 14f, Palette.dim)); box.addView(strength)
        AlertDialog.Builder(this).setTitle("New game").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Start") { _, _ ->
                skill = levels[(strength.checkedRadioButtonId - 100).coerceIn(0, 4)]
                prefs.edit().putInt("skill", skill).apply()
                human = if (color.checkedRadioButtonId == 101) Side.BLACK else Side.WHITE
                training = false; reset(Board().fen); showPlay()
                if (human == Side.BLACK) engineMove()
            }.setNegativeButton("Cancel", null).show()
    }

    fun newBoard() {
        view = BoardView(this); view.onSquare = { tap(it) }
        info = label("")
        micButton = button(micLabel(), Palette.green, 17f) { toggleMic() }
    }

    fun micLabel() = if (micOn) "⏹  Listening… tap to stop" else "🎤  Speaking"

    fun showPlay() {
        screen = PLAY; newBoard()
        val root = column()
        root.addView(header("Play", { showHome() }, tools(button("🔍 Analyze", Palette.blue) { analyse(startFen, history.toList(), human == Side.BLACK) })))
        root.addView(view); root.addView(info)
        root.addView(row(micButton))
        root.addView(row(button("↻ Repeat last") { repeatLast() }, button("≡ Repeat all") { repeatAll() }))
        root.addView(row(button("■ Stop voice", Palette.red) { stopVoice() }, button("👁 Show/Hide") { visibility() }))
        root.addView(row(button("♟ Position") { tts.stop(); sayPosition() }, button("↶ Undo") { undo() }))
        setContentView(page(root))
        render()
    }

    fun showSolve() {
        screen = SOLVE; newBoard()
        val root = column()
        val name = label("", 18f, Palette.gold)
        title2 = name
        val chips = LinearLayout(this)
        strip = chips
        root.addView(header("Training", { showTrain() }, tools(button("🔍 Analyze", Palette.blue) { analyse(startFen, history.toList(), false) })))
        root.addView(name)
        root.addView(HorizontalScrollView(this).apply { addView(chips) })
        root.addView(view); root.addView(info)
        root.addView(row(micButton))
        root.addView(row(button("↻ Repeat position") { tts.stop(); sayPosition() }, button("■ Stop voice", Palette.red) { stopVoice() }))
        root.addView(row(button("👁 Show/Hide") { visibility() }, button("⏭ Next") { nextTactic() }))
        root.addView(row(button("📁 Group") { chooseGroup(current) { render() } }, button("🗑 Delete") { confirmDelete(current) { nextAfterDelete() } }))
        setContentView(page(root))
    }

    fun openTactic(fen: String) {
        trainTab = 0
        leave(); training = true; current = fen
        showSolve(); loadTactic()
    }

    fun showTrain() {
        leave(); screen = TRAIN
        val all = store.all()
        val done = store.solved()
        if (openGroup == null) openGroup = all.find { it.fen == current }?.group
        val root = column()
        root.addView(header("Training", { showHome() }, tools(button("⬆ Upload", Palette.green) { if (!busy) picker.launch("*/*") })))
        root.addView(row(button("Tactics", if (trainTab == 0) Palette.blue else Palette.card) { trainTab = 0; showTrain() },
            button("Chess games", if (trainTab == 1) Palette.blue else Palette.card) { trainTab = 1; showTrain() }))
        if (trainTab == 1) { gameList(root); setContentView(page(root)); return }
        root.addView(row(button("📷 Photo of position", Palette.green) { askPhoto("board") }, button("🧠 Test position", Palette.green) { chooseTest() }))
        root.addView(label("${all.count { it.fen in done }} of ${all.size} solved", 14f, Palette.dim))
        var target: View? = null
        GROUPS.forEachIndexed { g, name ->
            val list = all.filter { it.group == name }
            val solvedCount = list.count { it.fen in done }
            val percent = if (list.isEmpty()) 0 else solvedCount * 100 / list.size
            val open = openGroup == name
            val card = column().apply { setPadding(dp(4), dp(2), dp(4), dp(6)); background = shape(Palette.card) }
            card.addView(button("${GROUP_ICONS[g]}  $name     $solvedCount/${list.size}  ·  $percent%   ${if (open) "▲" else "▼"}", Palette.card, 17f) {
                openGroup = if (open) "" else name; showTrain()
            })
            card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = percent; progressTintList = ColorStateList.valueOf(Palette.green)
            }, LinearLayout.LayoutParams(-1, dp(8)))
            if (open) list.forEachIndexed { i, t ->
                val solved = t.fen in done
                val text = "${if (solved) "✓ " else ""}${i + 1}. ${if (t.blackToMove) "Black" else "White"} to move" +
                    if (t.label.isEmpty()) "" else "\n${t.label}"
                val item = button(text, Palette.bg) { openTactic(t.fen) }
                item.background = pressable(if (solved) Palette.solved else Palette.bg, 12, if (t.fen == current) Palette.gold else 0)
                val more = button("⋮", Palette.bg, 20f) { tacticMenu(t.fen) }
                val line = LinearLayout(this).apply {
                    addView(item, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(more, LinearLayout.LayoutParams(dp(48), -1).apply { leftMargin = dp(4) })
                }
                card.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                if (t.fen == current) target = line
            }
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) })
        }
        root.addView(row(button("✎ Edit text") { editTactics() }, button("Reset progress") {
            AlertDialog.Builder(this).setTitle("Reset all solved marks?")
                .setPositiveButton("Reset") { _, _ -> store.resetSolved(); showTrain() }.setNegativeButton("Cancel", null).show()
        }))
        val scroll = page(root)
        setContentView(scroll)
        target?.let { v -> scroll.post { v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true) } }
    }

    fun tacticMenu(fen: String) {
        AlertDialog.Builder(this).setItems(arrayOf("Move to group", "Delete")) { _, i ->
            if (i == 0) chooseGroup(fen) { showTrain() } else confirmDelete(fen) { showTrain() }
        }.show()
    }

    fun chooseGroup(fen: String, after: () -> Unit) {
        AlertDialog.Builder(this).setTitle("Move to group").setItems((GROUPS + "Automatic").toTypedArray()) { _, i ->
            store.move(fen, GROUPS.getOrElse(i) { "" })
            openGroup = store.all().find { it.fen == fen }?.group ?: openGroup
            after()
        }.show()
    }

    fun confirmDelete(fen: String, after: () -> Unit) {
        AlertDialog.Builder(this).setTitle("Delete this tactic?")
            .setPositiveButton("Delete") { _, _ -> removedGroup = store.all().find { it.fen == fen }?.group ?: ""; store.delete(fen); after() }
            .setNegativeButton("Cancel", null).show()
    }

    fun nextAfterDelete() {
        val next = store.group(removedGroup).firstOrNull()
        if (next == null) showTrain() else openTactic(next.fen)
    }

    fun nextTactic() {
        if (busy) return
        val list = store.group(store.all().find { it.fen == current }?.group ?: return)
        val i = list.indexOfFirst { it.fen == current }
        openTactic(list[(i + 1) % list.size].fen)
    }

    fun analyse(fen: String, played: List<Move>, flip: Boolean) {
        val from = screen
        if (micOn) toggleMic()
        tts.stop(); screen = ANALYSE
        analysis = Analysis(this, fen, played, flip) {
            analysis = null
            when (from) { PLAY -> showPlay(); SOLVE -> { showSolve(); render() }; GAME -> showGame(); else -> showHome() }
        }.also { it.show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            ANALYSE -> analysis?.close()
            SOLVE, TEST, EDITOR, GAME -> showTrain()
            PLAY, TRAIN -> showHome()
            else -> finish()
        }
    }

    fun stopVoice() { tts.stop(); schedule(800) }

    fun speakAll(chunks: List<String>, gap: Long) {
        rec?.cancel(); tts.stop()
        for (x in chunks) {
            tts.speak(x, TextToSpeech.QUEUE_ADD, null, "p")
            tts.playSilentUtterance(gap, TextToSpeech.QUEUE_ADD, "s")
        }
        schedule(800)
    }

    fun sans() = MoveList(startFen).also { l -> history.forEach { l.add(it) } }.toSanArray().toList()

    fun spoken(i: Int, san: String): String {
        val mine = (i % 2 == 0) == (human == Side.WHITE)
        return "${if (mine) LANGS[lang].you else LANGS[lang].me} ${speakable(san, lang)}"
    }

    fun repeatLast() {
        val moves = sans()
        if (moves.isEmpty()) return speakAll(listOf(if (lang == 1) "Noch kein Zug" else if (lang == 2) "Chưa có nước đi" else "No moves yet"), 100)
        speakAll(moves.indices.toList().takeLast(2).map { spoken(it, moves[it]) }, pause)
    }

    fun repeatAll() {
        val moves = sans()
        if (moves.isEmpty()) return repeatLast()
        val word = if (lang == 1) "Zug" else if (lang == 2) "Nước" else "Move"
        speakAll(moves.chunked(2).mapIndexed { i, m -> "$word ${i + 1}. ${m.joinToString(", ") { speakable(it, lang) }}" }, pause)
    }

    fun listenIntent(): Intent {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGS[lang].locale)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 10)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        if (Build.VERSION.SDK_INT >= 33) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, expectedPhrases(board, lang))
        return i
    }

    fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    fun schedule(ms: Long = 400) { h.removeCallbacks(loop); if (micOn) h.postDelayed(loop, ms) }

    fun toggleMic() {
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
        micButton.text = micLabel()
        if (micOn) { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); schedule(0) }
        else { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); h.removeCallbacks(loop); rec?.destroy(); rec = null }
    }

    override fun onStop() { if (micOn) toggleMic(); super.onStop() }

    fun say(t: String, flush: Boolean = false) {
        last = t; rec?.cancel()
        tts.speak(t, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "b")
        schedule(800); render()
    }

    fun sayPosition() {
        val parts = position(board, lang)
        rec?.cancel()
        for (x in parts) {
            tts.speak(x, TextToSpeech.QUEUE_ADD, null, "p")
            tts.playSilentUtterance(pause, TextToSpeech.QUEUE_ADD, "s")
        }
        last = parts.joinToString(", "); schedule(800); render()
    }

    fun visibility(changed: () -> Unit = { render() }) {
        val on = booleanArrayOf(pieces, notation)
        AlertDialog.Builder(this).setTitle("Show").setMultiChoiceItems(arrayOf("Pieces", "Notation and text"), on) { _, i, v ->
            if (i == 0) pieces = v else notation = v; changed()
        }.setPositiveButton("OK", null).show()
    }

    fun language() {
        AlertDialog.Builder(this).setTitle("Spoken language").setItems(arrayOf("English", "Deutsch", "Tiếng Việt")) { _, i ->
            lang = i; prefs.edit().putInt("lang", i).apply()
            if (tts.setLanguage(Locale.forLanguageTag(LANGS[i].locale)) < 0) toast("Please install this voice in the phone's text-to-speech settings")
        }.show()
    }

    fun pauses() {
        val v = longArrayOf(500, 1000, 1500, 2000, 3000)
        AlertDialog.Builder(this).setTitle("Pause after each piece")
            .setItems(v.map { "${it / 1000.0} s" }.toTypedArray()) { _, i -> pause = v[i]; prefs.edit().putLong("pause", pause).apply() }.show()
    }

    fun tap(sq: Square) {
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

    fun move(m: Move) {
        if (training) return answer(m)
        val san = play(m)
        say("${LANGS[lang].you} ${speakable(san, lang)}", true)
        if (!over()) engineMove()
    }

    fun render() {
        if (screen != PLAY && screen != SOLVE) return
        view.board = board; view.flipped = human == Side.BLACK && !training
        view.pieces = pieces; view.last = history.lastOrNull()
        val numbered = sans().chunked(2).mapIndexed { i, m -> "${i + 1}. ${m.joinToString(" ")}" }.joinToString("  ")
        val ears = if (heardText.isEmpty()) "" else "\nHeard: $heardText"
        val head = if (training) "${if (board.sideToMove == Side.WHITE) "White" else "Black"} to move" else "Level $skill"
        info.text = if (notation) "$head\n$numbered\n$last$ears" else head + ears
        view.invalidate()
        if (screen == SOLVE) renderStrip()
    }

    fun renderStrip() {
        val now = store.all().find { it.fen == current } ?: return
        val list = store.group(now.group)
        val done = store.solved()
        val position = list.indexOfFirst { it.fen == current }
        val percent = list.count { it.fen in done } * 100 / list.size
        title2?.text = "${GROUP_ICONS[GROUPS.indexOf(now.group)]} ${now.group}  ·  ${position + 1} of ${list.size}  ·  $percent% done"
        openGroup = now.group
        val chips = strip ?: return
        chips.removeAllViews()
        list.forEachIndexed { i, t ->
            val chip = button("${i + 1}") { if (t.fen != current) openTactic(t.fen) }
            chip.background = pressable(if (t.fen in done) Palette.solved else Palette.card, 12, if (t.fen == current) Palette.gold else 0)
            chips.addView(chip, LinearLayout.LayoutParams(dp(52), -2).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        (chips.parent as? HorizontalScrollView)?.let { s -> s.post { chips.getChildAt(position)?.let { s.smoothScrollTo(it.left - dp(120), 0) } } }
    }

    fun reset(fen: String) { last = ""; heardText = ""; pending = null; board = Board().apply { loadFromFen(fen) }; startFen = fen; history.clear() }

    fun play(m: Move): String {
        board.doMove(m); history.add(m)
        return MoveList(startFen).also { l -> history.forEach { l.add(it) } }.toSanArray().last()
    }

    fun think(done: (Move) -> Unit) {
        val e = engine ?: return say("Engine not available")
        val fen = board.fen; val lv = if (training) 20 else skill; val mine = session
        busy = true
        io.execute {
            val best = runCatching { e.best(fen, lv) }.getOrNull()
            runOnUiThread { if (mine != session) return@runOnUiThread; busy = false; board.legalMoves().find { uci(it) == best }?.let(done) ?: say("Engine error") }
        }
    }

    fun over(): Boolean {
        if (board.isMated) say(LANGS[lang].mate) else if (board.isDraw) say(LANGS[lang].draw) else return false
        return true
    }

    fun engineMove() = think { m -> val san = play(m); say("${LANGS[lang].me} ${speakable(san, lang)}"); over() }

    fun heard(options: List<String>) {
        val text = options.firstOrNull()?.lowercase() ?: return
        if (screen == TEST) return testHeard(text)
        if (busy || (screen != PLAY && screen != SOLVE)) return
        if (listOf("repeat", "wiederhol", "nhắc lại").any { it in text }) {
            if (training) { tts.stop(); return sayPosition() }
            return if (listOf("all", "alle", "tất cả").any { it in text }) repeatAll() else repeatLast()
        }
        if (listOf("position", "stellung", "thế cờ").any { it in text }) return sayPosition()
        if (training && listOf("skip", "next").any { it == text }) return nextTactic()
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

    fun undo() {
        if (busy || training || history.size < 2) return
        repeat(2) { board.undoMove(); history.removeAt(history.lastIndex) }
        render()
    }

    fun loadTactic() {
        val t = store.all().find { it.fen == current } ?: return showTrain()
        try { reset(t.fen) } catch (e: Exception) { reset(Board().fen); return say("Invalid tactic, press next") }
        solution = t.solution.split(Regex("\\s+")).filter { it.isNotEmpty() }
        step = 0
        sayPosition()
    }

    fun matches(m: Move, expected: String) =
        uci(m) == expected.lowercase() || cleanSan(sanOf(board, m)) == cleanSan(expected)

    fun finished() {
        store.markSolved(current)
        val group = store.all().find { it.fen == current }?.group ?: return
        val list = store.group(group)
        val done = store.solved()
        val i = list.indexOfFirst { it.fen == current }
        val next = (1 until list.size).map { list[(i + it) % list.size] }.firstOrNull { it.fen !in done }
        if (next == null) {
            render()
            say(if (lang == 1) "Gruppe fertig" else if (lang == 2) "Đã xong nhóm này" else "Group completed")
        } else { current = next.fen; loadTactic() }
    }

    fun correct(m: Move) {
        val mine = play(m); step++
        say("${LANGS[lang].you} ${speakable(mine, lang)}", true)
        if (step >= solution.size || board.isMated || board.isDraw) { say(LANGS[lang].right); return finished() }
        val reply = board.legalMoves().find { matches(it, solution[step]) }
            ?: return say("Correct, but the stored line has an illegal reply")
        step++
        val san = play(reply); say("${LANGS[lang].right}. ${speakable(san, lang)}")
        if (step >= solution.size) finished()
    }

    fun answer(m: Move) {
        if (step < solution.size && matches(m, solution[step])) return correct(m)
        val e = engine
        if (e == null) return say(LANGS[lang].wrong, true)
        // A move that is not in the stored line is still accepted if Stockfish rates it as good as the best one.
        val fen = board.fen; val id = session
        busy = true
        io.execute {
            val result = runCatching {
                val top = e.analyze(fen, 1500).first()
                val mine = e.analyze(fen, 1500, 1, uci(m)).first()
                val good = if (top.score > 90000) mine.score > 90000 else mine.score >= top.score - 50
                Pair(good, mine.pv)
            }.getOrNull()
            runOnUiThread {
                if (id != session) return@runOnUiThread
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

    fun importGames(text: String) {
        val found = text.replace("\r", "").split(Regex("(?m)^(?=\\[Event )")).filter { it.isNotBlank() && "[FEN " !in it }.mapNotNull { g ->
            val parsed = parseNotation(g)
            fun tag(n: String) = Regex("\\[$n \"([^\"]*)\"]").find(g)?.groupValues?.get(1)?.takeIf { it != "?" }
            val name = listOfNotNull(tag("White"), tag("Black")).joinToString(" - ").ifEmpty { "Imported game" }
            if (parsed.sans.isEmpty()) null else ChessGame(name, parsed.sans.joinToString(" "))
        }
        games.save(games.all() + found)
        toast("${found.size} games added")
        showTrain()
    }

    /** PGN with [FEN] puzzles is taken as it is; complete games are searched for tactics by Stockfish. */
    fun importFile(text: String) {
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

    fun finishImport(found: List<String>) {
        val added = store.add(found)
        toast("$added tactics added")
        openGroup = null; current = ""; trainTab = 0
        showTrain()
    }

    fun level() {
        val levels = intArrayOf(0, 5, 10, 15, 20)
        AlertDialog.Builder(this).setTitle("Engine level")
            .setSingleChoiceItems(levels.map { "$it" }.toTypedArray(), levels.indexOf(skill)) { d, i ->
                skill = levels[i]; prefs.edit().putInt("skill", levels[i]).apply(); render(); d.dismiss()
            }.show()
    }

    fun editTactics() {
        val box = EditText(this).apply { setText(store.text()); minLines = 6 }
        AlertDialog.Builder(this).setTitle("One per line: FEN | solution | name | group").setView(box)
            .setPositiveButton("Save") { _, _ -> store.saveText(box.text.toString()); showTrain() }
            .setNegativeButton("Cancel", null).show()
    }

    override fun onDestroy() { rec?.destroy(); analysis?.release(); recognizer?.close(); h.removeCallbacksAndMessages(null); tts.shutdown(); engine?.close(); io.shutdownNow(); super.onDestroy() }
}
