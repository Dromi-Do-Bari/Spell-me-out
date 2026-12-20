#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d)
trap 'rm -rf "$dest"' EXIT
ecj=${ECJ:-${ANDROID_HOME:-/workspace/android-sdk}/ecj.jar}
if [[ -f $ecj ]]; then
    compiler=(java -jar "$ecj" -1.8)
else
    compiler=(javac --release 8)
fi
"${compiler[@]}" -proc:none -encoding UTF-8 -d "$dest" \
    src/TinyLlama.java src/Predictor.java src/Spelling.java src/SwipeDecoder.java src/Glyphs.java src/WordDeletion.java tests/*.java
for test in ModelTest PredictorTest SwipeTest GlyphTest WordDeletionTest; do
    java -cp "$dest" dev.spellmeout.ime."$test"
done
