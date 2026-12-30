# Bchess (Blindchess)
## Build
A) GitHub: upload this folder to a repository (include `.github`), open Actions > Build APK, download Bchess-apk.
B) Android Studio: download stockfish-android-armv8.tar from the Stockfish releases, copy the binary to
`app/src/main/jniLibs/arm64-v8a/libstockfish.so`, then Run. Needs an arm64 phone.

## Use
Say "knight f3", "e4", "bishop takes c4", "castle short", "e8 queen", "repeat", "position".
Tactics: `FEN | solution`, e.g. `<FEN> | Qxh7+ Kf8 Qh8#` (your moves and replies in turn).
Leave the solution empty to let Stockfish judge a single move.
Stockfish is GPLv3: if you share the app, you must follow that license.

## Version 3
Upload a PGN: puzzles ([FEN] + short solution) are added directly; complete games are searched by Stockfish.
Tactics shows the list; solved ones are green. Stockfish also accepts other moves that are just as good.

## Version 4
Home: Play, Train, Analysis, settings menu. Tactics are grouped (Pawn, Knight, Bishop, Rook, Queen, King);
"King" means more than 6 pieces besides kings and pawns are still on the board.
`app/debug.keystore` keeps the signature the same, so later APKs install over this one. Upload it too.

## Version 5
New icon, settings menu on every screen, Test position, photo of a position (Train > Tactics) and
photo of game notation (Train > Chess games). Notation is read on the phone (ML Kit); with an optional
Anthropic API key (menu > AI photo key) Claude reads both kinds of photo.

## Version 6
Board photos are recognised on the phone (no API). The model is chesscam-mobilenetv4 by PBatch23888 (MIT on its model card);
its training data includes non-commercial sets, so ask its author before selling an app with it.
The build downloads it automatically.
