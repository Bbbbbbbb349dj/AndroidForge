#!/usr/bin/env bash
set -euo pipefail

out="$PWD/smoke-output"
mkdir -p "$out"
adb shell getprop > "$out/emulator-properties.txt"
adb shell getprop ro.build.version.sdk | tr -d '\r' | grep -qx 36
adb shell getprop ro.product.cpu.abilist | grep -q arm64-v8a
trap 'adb logcat -d -v threadtime > "$out/logcat.txt" || true' EXIT

tools="$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
android_jar="$ANDROID_HOME/platforms/android-36/android.jar"
if [ ! -f "$android_jar" ]; then
    "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "platforms;android-36"
fi
if ! command -v ffmpeg >/dev/null; then
    sudo apt-get update -qq
    sudo apt-get install -y -qq ffmpeg
fi
fixture="$(mktemp -d)"
mkdir -p "$fixture/assets" "$fixture/classes" "$fixture/dex"
ffmpeg -y -v error -f lavfi -i testsrc2=size=320x180:rate=24 -f lavfi -i sine=frequency=440:sample_rate=48000 \
    -t 12 -c:v libx264 -pix_fmt yuv420p -c:a aac -movflags +faststart "$fixture/assets/fixture.mp4"
ffmpeg -y -v error -f lavfi -i testsrc2=size=320x180:rate=24 -f lavfi -i sine=frequency=440:sample_rate=48000 \
    -t 12 -c:v libx264 -profile:v high10 -pix_fmt yuv420p10le -c:a aac -movflags +faststart "$fixture/assets/high10.mp4"
javac --release 8 -cp "$android_jar" -d "$fixture/classes" qa/FixtureActivity.java
find "$fixture/classes" -name '*.class' -print0 | xargs -0 "$tools/d8" --min-api 23 --lib "$android_jar" --output "$fixture/dex"
"$tools/aapt2" link --manifest qa/fixture-manifest.xml -I "$android_jar" -A "$fixture/assets" -o "$fixture/fixture-unsigned.apk"
zip -q -j "$fixture/fixture-unsigned.apk" "$fixture/dex/classes.dex"
"$tools/zipalign" -f 4 "$fixture/fixture-unsigned.apk" "$fixture/fixture-aligned.apk"
keytool -genkeypair -keyalg RSA -keysize 2048 -dname CN=Fusion-QA -validity 2 -alias fixture \
    -keystore "$fixture/fixture.jks" -storepass fixturepass -keypass fixturepass >/dev/null 2>&1
"$tools/apksigner" sign --ks "$fixture/fixture.jks" --ks-pass pass:fixturepass --out "$fixture/fixture.apk" "$fixture/fixture-aligned.apk"
adb install "$fixture/fixture.apk"

# The emulator can boot and prepare its test provider while AndroidForge builds the application.
release="nuvio-fusion-candidate-$FUSION_BUILD_RUN"
for (( attempt=0; attempt<100; attempt++ )); do
    conclusion="$(gh run view "$FUSION_BUILD_RUN" --json conclusion --jq .conclusion)"
    if [ "$conclusion" = success ]; then break; fi
    if [ -n "$conclusion" ]; then
        echo "AndroidForge finished with $conclusion" | tee "$out/install-result.txt"
        exit 1
    fi
    sleep 25
done
gh release download "$release" -p "$FUSION_APK" -p SHA256SUMS.txt -D "$fixture"
(cd "$fixture" && sed 's#fusion-output/##' SHA256SUMS.txt | sha256sum -c -) | tee "$out/sha256.txt"
"$tools/apksigner" verify --verbose --print-certs "$fixture/$FUSION_APK" > "$out/signature.txt"
adb install "$fixture/$FUSION_APK" | tee "$out/install-result.txt"
adb shell am start -W -n com.nuvio.enhanced/com.nuvio.app.MainActivity | tee "$out/launch.txt"
sleep 5
adb shell pidof com.nuvio.enhanced
smoke_first_frame() {
    local name=$1
    local high10=$2
    adb shell am force-stop com.nuvio.enhanced
    adb logcat -c
    adb shell am start -W -n com.nuvio.fusion.fixture/.FixtureActivity --ez high10 "$high10"
    for (( attempt=0; attempt<40; attempt++ )); do
        adb logcat -d -v brief -s NuvioPlayerDiag:I '*:S' > "$out/$name-first-frame.txt"
        if grep -q 'firstFrame attempt=' "$out/$name-first-frame.txt"; then
            adb shell pidof com.nuvio.enhanced
            adb exec-out screencap -p > "$out/$name-local-playback.png"
            echo "$name first frame observed" | tee -a "$out/playback-result.txt"
            return 0
        fi
        sleep 1
    done
    echo "$name first frame unavailable" | tee -a "$out/playback-result.txt"
    adb logcat -d -v threadtime > "$out/$name-logcat.txt"
    return 1
}
smoke_first_frame h264-baseline false
smoke_first_frame h264-high10 true
