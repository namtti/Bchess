package com.bchess

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import com.github.bhlangonijr.chesslib.*
import java.io.File
import kotlin.concurrent.thread

// ---------- settings menu, on Home, Play and every Train screen
fun MainActivity.menuButton(): Button {
    val menu = button("⋮", Palette.bg, 24f) {}
    menu.setOnClickListener {
        PopupMenu(this, menu).also { popup ->
            listOf("Level", "Language", "Pause", "AI photo key").forEach { popup.menu.add(it) }
            popup.setOnMenuItemClickListener {
                when (it.title.toString()) { "Level" -> level(); "Language" -> language(); "Pause" -> pauses(); else -> photoKey() }
                true
            }
        }.show()
    }
    return menu
}

fun MainActivity.tools(vararg views: View) = LinearLayout(this).apply {
    for (v in views) addView(v, LinearLayout.LayoutParams(-2, -2))
    addView(menuButton(), LinearLayout.LayoutParams(dp(48), -2))
}

private fun MainActivity.key() = prefs.getString("apiKey", "")!!

fun MainActivity.photoKey() {
    val box = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        hint = if (key().isEmpty()) "Anthropic API key" else "A key is saved"
    }
    AlertDialog.Builder(this).setTitle("AI photo key (optional)")
        .setMessage("Board photos are recognised on the phone without any key. With your own Anthropic API key, Claude reads notation photos, which helps with handwriting. The photo is sent to Anthropic and billed to your API account.")
        .setView(box)
        .setPositiveButton("Save") { _, _ -> box.text.toString().trim().let { if (it.isNotEmpty()) prefs.edit().putString("apiKey", it).apply() } }
        .setNeutralButton("Remove key") { _, _ -> prefs.edit().remove("apiKey").apply() }
        .setNegativeButton("Cancel", null).show()
}

// ---------- taking or choosing a photo
fun MainActivity.askPhoto(purpose: String) {
    AlertDialog.Builder(this).setTitle(if (purpose == "board") "Photo of a position" else "Photo of game notation")
        .setItems(arrayOf("Take a photo", "Choose from gallery")) { _, i ->
            prefs.edit().putString("photoFor", purpose).apply()
            if (i == 1) pickImage.launch("image/*")
            else {
                val file = File(cacheDir, "photos").apply { mkdirs() }.resolve("shot.jpg")
                file.delete()
                val uri = FileProvider.getUriForFile(this, "com.bchess.files", file)
                shot = uri
                prefs.edit().putString("shot", uri.toString()).apply()
                runCatching { camera.launch(uri) }.onFailure { toast("No camera app found") }
            }
        }.show()
}

// ---------- photo or manual set-up of a position -> tactic
fun MainActivity.showEditor(photo: Bitmap?) {
    leave(); screen = EDITOR
    val root = column()
    root.addView(header("New position", { showTrain() }, tools()))
    if (photo != null) root.addView(ImageView(this).apply { setImageBitmap(photo); adjustViewBounds = true }, LinearLayout.LayoutParams(-1, dp(220)))
    val status = label("Choose a piece, then tap the squares.", 14f, Palette.dim)
    val editor = EditorView(this)
    val turn = RadioGroup(this).apply {
        orientation = LinearLayout.HORIZONTAL
        listOf("White to move", "Black to move").forEachIndexed { i, n -> addView(RadioButton(context).apply { text = n; setTextColor(Palette.text); id = 200 + i; isChecked = i == 0 }) }
    }
    root.addView(status); root.addView(editor); root.addView(turn)
    root.addView(row(button("Start position") { editor.placement = placementOf(Board().fen); editor.invalidate() },
        button("Clear") { editor.placement = emptyPlacement(); editor.invalidate() }))
    root.addView(row(button("⟳ Turn board") {
        val old = editor.placement
        editor.placement = Array(64) { old[(it % 8) * 8 + 7 - it / 8] }
        editor.unsure = emptySet(); editor.invalidate()
    }))
    root.addView(row(button("✓ Confirm position", Palette.green, 17f) { confirmPosition(editor.placement, turn.checkedRadioButtonId == 201) }))
    setContentView(page(root))
    if (photo == null) return
    status.text = "Recognising the pieces…"
    val id = session
    io.execute {
        val result = runCatching {
            val r = recognizer ?: Recognizer(this).also { recognizer = it }
            r.read(photo)
        }
        runOnUiThread {
            if (id != session) return@runOnUiThread
            val found = result.getOrNull()
            if (found == null) status.text = "Recognition failed: ${result.exceptionOrNull()?.message}. Set up the pieces yourself."
            else {
                editor.placement = found.placement; editor.unsure = found.unsure; editor.invalidate()
                status.text = "Compare with the photo and correct mistakes. Yellow squares are uncertain. If the board is sideways, use Turn board."
            }
        }
    }
}

private fun MainActivity.confirmPosition(p: Placement, black: Boolean) {
    problemWith(p, black)?.let { return toast(it) }
    val fen = fenOf(p, black)
    AlertDialog.Builder(this).setTitle("FEN").setMessage(fen)
        .setPositiveButton("Save as tactic") { _, _ -> saveTactic(p, black) }
        .setNeutralButton("Copy FEN") { _, _ ->
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("FEN", fen))
            toast("FEN copied")
        }
        .setNegativeButton("Back", null).show()
}

private fun MainActivity.saveTactic(p: Placement, black: Boolean) {
    if (busy) return
    problemWith(p, black)?.let { return toast(it) }
    val fen = fenOf(p, black)
    val e = engine
    val id = session
    busy = true
    toast("Stockfish is looking for the solution…")
    io.execute {
        val solution = runCatching { e!!.analyze(fen, 2500).first().pv.let { solutionLine(fen, it) } }.getOrDefault("")
        runOnUiThread {
            if (id != session) return@runOnUiThread
            busy = false
            if (store.add(listOf("$fen | $solution | Photo")) == 0) toast("This position is already in your tactics")
            current = fen; openGroup = null; trainTab = 0
            showTrain()
        }
    }
}

// ---------- photo of notation -> chess game
fun MainActivity.showNotation(photo: Bitmap?, editing: Int = -1) {
    leave(); screen = EDITOR
    val old = games.all().getOrNull(editing)
    val root = column()
    root.addView(header("Game notation", { showTrain() }, tools()))
    if (photo != null) root.addView(ImageView(this).apply { setImageBitmap(photo); adjustViewBounds = true }, LinearLayout.LayoutParams(-1, dp(260)))
    fun input(hintText: String, value: String) = EditText(this).apply { hint = hintText; setText(value); setTextColor(Palette.text); setHintTextColor(Palette.dim) }
    val name = input("Name of the game", old?.name ?: "")
    val text = input("1. e4 e5 2. Nf3 …", old?.moves?.split(" ")?.chunked(2)?.mapIndexed { i, m -> "${i + 1}. ${m.joinToString(" ")}" }?.joinToString("\n") ?: "")
    text.minLines = 8
    val status = label("", 14f, Palette.gold)
    fun check(): Parsed {
        val parsed = parseNotation(text.text.toString())
        status.text = "${parsed.sans.size} half-moves read." + (parsed.problem?.let { "\n$it. Correct the text and check again." } ?: "")
        return parsed
    }
    fun save(parsed: Parsed) {
        val list = games.all().toMutableList()
        val game = ChessGame(name.text.toString().trim().ifEmpty { "Game ${list.size + 1}" }, parsed.sans.joinToString(" "))
        if (old != null) list[editing] = game else list.add(game)
        games.save(list); trainTab = 1; showTrain()
    }
    root.addView(name); root.addView(text); root.addView(status)
    root.addView(row(button("Check moves") { check() }, button("✓ Save game", Palette.green) {
        val parsed = check()
        if (parsed.sans.isEmpty()) toast("No moves found")
        else if (parsed.problem == null) save(parsed)
        else AlertDialog.Builder(this).setTitle(parsed.problem)
            .setPositiveButton("Save the first ${parsed.sans.size}") { _, _ -> save(parsed) }.setNegativeButton("Correct it", null).show()
    }))
    setContentView(page(root))
    if (photo == null) return
    status.text = "Reading the photo…"
    val id = session
    fun show(found: String) { if (id == session) { text.setText(found); check() } }
    fun fail(why: String) { if (id == session) status.text = why }
    val apiKey = key()
    if (apiKey.isEmpty()) readText(photo, ::show, ::fail)
    else thread {
        val reply = runCatching { askClaude(apiKey, photo, "Transcribe the chess moves in this photo. Reply with only the moves, numbered, in English algebraic notation (K Q R B N).") }
        runOnUiThread { reply.onSuccess { show(it) }.onFailure { fail(it.message ?: "Reading failed") } }
    }
}

// ---------- list of games inside Train
fun MainActivity.gameList(root: LinearLayout) {
    root.addView(row(button("📷 Photo of notation", Palette.green) { askPhoto("game") }, button("✎ Type a game") { showNotation(null) }))
    val list = games.all()
    if (list.isEmpty()) root.addView(label("No games yet. Take a photo of a scoresheet, type the moves or upload a PGN.", 15f, Palette.dim))
    list.forEachIndexed { i, g ->
        val n = g.moves.split(" ").size
        root.addView(row(button("♟ ${g.name}\n${(n + 1) / 2} moves") { gameIndex = i; gameAt = 0; showGame() }))
    }
}

fun MainActivity.showGame() {
    val game = games.all().getOrNull(gameIndex) ?: return showTrain()
    leave(); screen = GAME
    val moves = movesOf(game.moves)
    val sans = game.moves.split(" ").take(moves.size)
    val board = BoardView(this)
    val info = label("")
    fun draw() {
        val b = Board(); moves.take(gameAt).forEach { b.doMove(it) }
        board.board = b; board.pieces = pieces; board.last = moves.getOrNull(gameAt - 1); board.invalidate()
        info.text = if (notation) sans.mapIndexed { i, s ->
            (if (i % 2 == 0) "${i / 2 + 1}. " else "") + if (i == gameAt - 1) "[$s]" else s
        }.joinToString(" ") else ""
    }
    fun go(to: Int, speak: Boolean) {
        gameAt = to.coerceIn(0, moves.size); draw()
        if (speak && gameAt > 0) speakAll(listOf(speakable(sans[gameAt - 1], lang)), 100)
    }
    val root = column()
    root.addView(header(game.name, { showTrain() }, tools(button("🔍", Palette.blue) { analyse(Board().fen, moves.take(gameAt), false) })))
    root.addView(board); root.addView(info)
    root.addView(row(button("⏮") { go(0, false) }, button("◀") { go(gameAt - 1, false) }, button("▶ Next", Palette.green) { go(gameAt + 1, true) }, button("⏭") { go(moves.size, false) }))
    root.addView(row(button("≡ Read all") { speakAll(sans.chunked(2).mapIndexed { i, m -> "${i + 1}. ${m.joinToString(", ") { speakable(it, lang) }}" }, pause) },
        button("♟ Position") { speakAll(position(board.board, lang), pause) }, button("■ Stop voice", Palette.red) { stopVoice() }))
    root.addView(row(button("👁 Show/Hide") { visibility { draw() } }, button("Find tactics") {
        if (!busy) importFile("[Event \"${game.name}\"]\n[White \"${game.name}\"]\n\n" + sans.mapIndexed { i, s -> (if (i % 2 == 0) "${i / 2 + 1}. " else "") + s }.joinToString(" ") + " *")
    }))
    root.addView(row(button("✎ Edit") { showNotation(null, gameIndex) }, button("🗑 Delete") {
        AlertDialog.Builder(this).setTitle("Delete this game?").setPositiveButton("Delete") { _, _ ->
            games.save(games.all().filterIndexed { i, _ -> i != gameIndex }); showTrain()
        }.setNegativeButton("Cancel", null).show()
    }))
    setContentView(page(root))
    draw()
}

// ---------- test position: listen, then set up the pieces from memory
fun MainActivity.chooseTest() {
    val all = store.all()
    val names = listOf("All") + GROUPS.filter { g -> all.any { it.group == g } }
    AlertDialog.Builder(this).setTitle("Test position").setItems(names.toTypedArray()) { _, i ->
        testList = if (i == 0) all.map { it.fen } else all.filter { it.group == names[i] }.map { it.fen }
        testAt = 0
        if (testList.isNotEmpty()) showTest()
    }.show()
}

fun MainActivity.showTest() {
    leave(); screen = TEST
    val fen = testList[testAt % testList.size]
    val target = placementOf(fen)
    val editor = EditorView(this)
    val status = label("", 16f, Palette.gold)
    fun read() {
        val b = runCatching { Board().apply { loadFromFen(fen) } }.getOrNull() ?: return toast("Invalid position")
        speakAll(position(b, lang), pause)
    }
    micButton = button(micLabel(), Palette.card) { toggleMic() }
    testReread = { read() }
    val root = column()
    root.addView(header("Test position", { showTrain() }, tools()))
    root.addView(editor); root.addView(status)
    root.addView(row(button("✓ Check", Palette.green, 17f) {
        val wrong = (0..63).filter { editor.placement[it] != target[it] }.toSet()
        editor.wrong = wrong; editor.invalidate()
        if (wrong.isEmpty()) askContinue()
        else {
            status.text = "✕ ${wrong.size}"
            speakAll(listOf(if (lang == 1) "${wrong.size} Felder sind falsch" else if (lang == 2) "${wrong.size} ô bị sai" else "${wrong.size} squares are wrong"), 100)
        }
    }))
    root.addView(row(button("↻ Repeat") { read() }, button("■ Stop voice", Palette.red) { stopVoice() }))
    root.addView(row(button("Clear") { editor.placement = emptyPlacement(); editor.wrong = emptySet(); status.text = ""; editor.invalidate() }, button("⏭ Next") { testAt++; showTest() }))
    root.addView(row(micButton))
    setContentView(page(root))
    read()
}

private fun MainActivity.askContinue() {
    speakAll(listOf(if (lang == 1) "Alles richtig. Weitermachen?" else if (lang == 2) "Đúng hết. Làm tiếp không?" else "All correct. Continue?"), 100)
    testDialog = AlertDialog.Builder(this).setTitle("All correct! Continue?")
        .setPositiveButton("Yes") { _, _ -> testAt++; showTest() }
        .setNegativeButton("No") { _, _ -> showTrain() }.show()
}

fun MainActivity.testHeard(text: String) {
    val words = text.split(" ")
    val dialog = testDialog
    if (dialog != null && dialog.isShowing) {
        if (words.any { it in listOf("yes", "yeah", "yep", "ja", "có", "vâng") }) { dialog.dismiss(); testAt++; showTest() }
        else if (words.any { it in listOf("no", "nope", "nein", "không") }) { dialog.dismiss(); showTrain() }
    } else if (listOf("repeat", "wiederhol", "nhắc lại", "position").any { it in text }) testReread()
}
