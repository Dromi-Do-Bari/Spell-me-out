#!/usr/bin/env bash
# Standalone debug build. Requires a JDK or Java runtime with Eclipse ECJ.
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-/workspace/android-sdk}
bt=$sdk/build-tools/35.0.0
jar=$sdk/platforms/android-35/android.jar
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
out=${1:-build/Spell-me-out.apk}
key=${DEBUG_KEYSTORE:-build/debug.jks}
mkdir -p "$dir/classes" "$(dirname "$out")" "$(dirname "$key")"
for name in en ru; do
    test -s "assets/$name.bin" && test -s "assets/$name.lex" || exit 1
done
"$bt/aapt2" compile --dir res -o "$dir/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml -A assets -o "$dir/base.apk" "$dir/res.zip"
if [[ -f $sdk/ecj.jar ]]; then
    java -jar "$sdk/ecj.jar" -1.8 -proc:none -encoding UTF-8 -cp "$jar" -d "$dir/classes" src/*.java
else
    javac --release 8 -proc:none -encoding UTF-8 -cp "$jar" -d "$dir/classes" src/*.java
fi
python3 -m zipfile -c "$dir/code.jar" "$dir/classes/dev"
"$bt/d8" --min-api 26 --lib "$jar" --output "$dir" "$dir/code.jar"
python3 -c 'import sys,zipfile; zipfile.ZipFile(sys.argv[1],"a").write(sys.argv[2],"classes.dex")' "$dir/base.apk" "$dir/classes.dex"
"$bt/zipalign" 4 "$dir/base.apk" "$dir/aligned.apk"
if ! test -f "$key"; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 3650 -dname CN=AndroidDebug
fi
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --out "$dir/keyboard.apk" "$dir/aligned.apk"
"$bt/apksigner" verify --verbose "$dir/keyboard.apk"
"$bt/zipalign" -c 4 "$dir/keyboard.apk"
"$bt/aapt2" dump xmltree "$dir/keyboard.apk" --file AndroidManifest.xml | grep BIND_INPUT_METHOD
"$bt/aapt2" dump badging "$dir/keyboard.apk" | grep "provides-component:'ime'"
"$bt/aapt2" dump permissions "$dir/keyboard.apk" > "$dir/permissions"
if grep -q 'uses-permission' "$dir/permissions"; then exit 1; fi
cp "$dir/keyboard.apk" "$out"
sha256sum "$out"
