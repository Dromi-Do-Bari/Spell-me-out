#!/usr/bin/env bash
# From the project root, run tests/android/run.sh path/to/freshly-built.apk
# The first run downloads about 480 MB of Robolectric and Android dependencies.
set -euo pipefail

apk=$(realpath "${1:?Pass the APK built from the current source tree}")
test -r "$apk"
cd "$(dirname "$0")/../.."
cache=${ROBOLECTRIC_CACHE:-"$PWD/build/robolectric"}
mkdir -p "$cache"
cache=$(realpath "$cache")
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out/com/android/tools"

# Runtime dependency closure of Robolectric 4.15.1 and JUnit 4.13.2 plus
# Android 8.0 and 15. AndroidX AARs contain classes.jar rather than .class files.
classpath=
while read -r hash path; do
    base=https://repo.maven.apache.org/maven2
    if [[ $path == androidx/* ]]; then base=https://dl.google.com/dl/android/maven2; fi
    file="$cache/${path##*/}"
    if [[ ! -s $file ]]; then
        curl -fsSL --retry 2 "$base/$path" -o "$out/artifact"
        echo "$hash  $out/artifact" | sha256sum --check --quiet
        mv "$out/artifact" "$file"
    else
        echo "$hash  $file" | sha256sum --check --quiet
    fi
    if [[ $file == *.aar ]]; then
        unzip -p "$file" classes.jar > "$out/${file##*/}.jar"
        file="$out/${file##*/}.jar"
    fi
    classpath="$classpath$file:"
done < tests/android/artifacts.sha256

# Robolectric loads resources and assets from the APK, code from the JVM.
cat > "$out/com/android/tools/test_config.properties" <<CFG
android_merged_manifest=$PWD/AndroidManifest.xml
android_resource_apk=$apk
android_custom_package=dev.spellmeout.ime
CFG
ecj=${ECJ:-${ANDROID_HOME:-/workspace/android-sdk}/ecj.jar}
if [[ -f $ecj ]]; then
    compiler=(java -XX:ActiveProcessorCount=2 -Xmx512m -jar "$ecj" -1.8)
else
    compiler=(javac --release 8)
fi
"${compiler[@]}" -proc:none -encoding UTF-8 -cp "${classpath%:}" -d "$out" src/*.java tests/android/KeyboardTest.java
java -XX:ActiveProcessorCount=2 -Xmx1200m -Duser.home="$out" -Drobolectric.offline=true \
    -Drobolectric.usePreinstrumentedJars=false -Drobolectric.dependency.dir="$cache" \
    -cp "$classpath$out" org.junit.runner.JUnitCore dev.spellmeout.ime.KeyboardTest
