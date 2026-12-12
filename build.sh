#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-34/android.jar"

if [[ -n "${JAVA_HOME:-}" ]]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

mkdir -p build
stage="$(mktemp -d "$PWD/build/stage.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage"/{aar,library-classes,app-classes,dex,generated}

javac --release 8 -classpath "$platform" -d "$stage/library-classes" island/src/*.java
jar cf "$stage/aar/classes.jar" -C "$stage/library-classes" .
cp island/AndroidManifest.xml "$stage/aar/"
touch "$stage/aar/R.txt"
(cd "$stage/aar" && zip -q "$stage/IslandNotification.aar" AndroidManifest.xml R.txt classes.jar)

if [[ "${1:-}" != "--library-only" ]]; then
    shizuku_version=13.1.5
    shizuku_jars=()
    mkdir -p build/shizuku
    for artifact in aidl shared api provider; do
        aar="build/shizuku/$artifact-$shizuku_version.aar"
        if [[ ! -f "$aar" ]]; then
            curl --fail --silent --show-error --location \
                "https://repo.maven.apache.org/maven2/dev/rikka/shizuku/$artifact/$shizuku_version/$artifact-$shizuku_version.aar" \
                -o "$stage/$artifact.aar"
            mv "$stage/$artifact.aar" "$aar"
        fi
        unzip -p "$aar" classes.jar > "$stage/shizuku-$artifact.jar"
        shizuku_jars+=("$stage/shizuku-$artifact.jar")
    done
    shizuku_classpath=$(IFS=:; printf '%s' "${shizuku_jars[*]}")
    "$tools/aidl" --lang=java -I src -o "$stage/generated" src/local/droplet/poc/IPencilMenuService.aidl

    mkdir -p "$stage/apk-assets/licenses"
    cp LICENSE licenses/Shizuku-API.txt "$stage/apk-assets/licenses/"
    "$tools/aapt2" compile --dir res -o "$stage/resources.zip"
    "$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml \
        --java "$stage/generated" -A "$stage/apk-assets" -o "$stage/unsigned.apk" "$stage/resources.zip"

    # Compile the sample against the same classes.jar distributed in the AAR.
    unzip -p "$stage/IslandNotification.aar" classes.jar > "$stage/island.jar"
    javac --release 8 -classpath "$platform:$stage/island.jar:$shizuku_classpath" -d "$stage/app-classes" \
        src/*.java "$stage/generated/local/droplet/poc/"*.java
    jar cf "$stage/app.jar" -C "$stage/app-classes" .
    "$tools/d8" --min-api 26 --lib "$platform" --output "$stage/dex" \
        "$stage/app.jar" "$stage/island.jar" "${shizuku_jars[@]}"
    (cd "$stage/dex" && zip -jq "$stage/unsigned.apk" classes.dex)
    "$tools/zipalign" -f 4 "$stage/unsigned.apk" "$stage/aligned.apk"

    if [[ ! -f build/debug.keystore ]]; then
        keytool -genkeypair -keystore build/debug.keystore -storepass android \
            -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
            -validity 10000 -dname 'CN=Droplet PoC' >/dev/null 2>&1
    fi
    "$tools/apksigner" sign --ks build/debug.keystore --ks-pass pass:android \
        --out "$stage/Droplet-PoC.apk" "$stage/aligned.apk"
    "$tools/apksigner" verify "$stage/Droplet-PoC.apk"
    cp "$stage/Droplet-PoC.apk" build/

    if [[ "${1:-}" == "--with-notification-test-app" ]]; then
        mkdir -p "$stage"/{test-classes,test-dex}
        javac --release 8 -classpath "$platform" -d "$stage/test-classes" notification-test-app/*.java
        jar cf "$stage/test.jar" -C "$stage/test-classes" .
        "$tools/d8" --min-api 26 --lib "$platform" --output "$stage/test-dex" "$stage/test.jar"
        "$tools/aapt2" link -I "$platform" --manifest notification-test-app/AndroidManifest.xml \
            -o "$stage/test-unsigned.apk"
        (cd "$stage/test-dex" && zip -jq "$stage/test-unsigned.apk" classes.dex)
        "$tools/zipalign" -f 4 "$stage/test-unsigned.apk" "$stage/test-aligned.apk"
        "$tools/apksigner" sign --ks build/debug.keystore --ks-pass pass:android \
            --out "$stage/NotiDock-Test.apk" "$stage/test-aligned.apk"
        "$tools/apksigner" verify "$stage/NotiDock-Test.apk"
        cp "$stage/NotiDock-Test.apk" build/
    fi
fi

cp "$stage/IslandNotification.aar" build/
printf 'Built %s\n' "$PWD/build/IslandNotification.aar"
