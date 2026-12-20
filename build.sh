#!/usr/bin/env bash
# Standalone Android SDK build. Cache the verified QR reader between builds.
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
if [[ -z ${JAVA_HOME:-} ]]; then
    for jdk in "$HOME"/.jdks/jdk-21*; do
        [[ -x "$jdk/bin/java" ]] && export JAVA_HOME="$jdk"
    done
fi
export PATH="${JAVA_HOME:-/usr}/bin:$sdk/build-tools/36.0.0:$PATH"
api="$sdk/platforms/android-36/android.jar"
mkdir -p build lib
tmp=$(mktemp -d "$PWD"/build/relay.XXXXXXXX)
trap 'rm -rf "$tmp"' EXIT
if [[ ! -f lib/zxing.jar ]]; then
    curl --fail --silent --show-error --location --retry 3 \
        https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar -o "$tmp/zxing.jar"
    mv "$tmp/zxing.jar" lib/zxing.jar
fi
echo '8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  lib/zxing.jar' | sha256sum -c -
manifest=android/AndroidManifest.xml
if [[ -n ${RELAY_VERSION:-} || -n ${RELAY_KEYSTORE:-} ]]; then
    : "${RELAY_VERSION:?Set a numeric x.y.z release version}"
    : "${RELAY_STORE_PASSWORD:?Missing release password}"
    key="${RELAY_KEYSTORE:?Missing release key}"
    [[ -s $key && $RELAY_VERSION =~ ^(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)$ ]] || exit 1
    code=$((BASH_REMATCH[1]*10000+BASH_REMATCH[2]*100+BASH_REMATCH[3]))
    ((code > 0))
    sed -E -e 's/package="io.masher.relay"/package="io.masher.relay.play"/' \
        -e 's/android:name="\./android:name="io.masher.relay./' \
        -e "s/versionName=\"[^\"]+\"/versionName=\"$RELAY_VERSION\"/" \
        -e "s/versionCode=\"[0-9]+\"/versionCode=\"$code\"/" "$manifest" > "$tmp/AndroidManifest.xml"
    manifest="$tmp/AndroidManifest.xml"
else
    key="$HOME/.android/debug.keystore"
    if [[ ! -e "$key" ]]; then
        mkdir -p "$(dirname "$key")"
        keytool -genkeypair -keystore "$key" -storepass android -keypass android -keyalg RSA -validity 10000 -alias androiddebugkey -dname "CN=Android Debug"
    fi
    export RELAY_STORE_PASSWORD=android
fi
mkdir "$tmp/classes"
aapt2 compile --dir android/res -o "$tmp/res.zip"
aapt2 link -I "$api" --manifest "$manifest" -A android/assets -o "$tmp/app.apk" "$tmp/res.zip"
javac -source 11 -target 11 -Xlint:-options -cp "$api:lib/zxing.jar" -d "$tmp/classes" android/src/io/masher/relay/*.java
d8 --lib "$api" --min-api 29 --output "$tmp" lib/zxing.jar "$tmp"/classes/io/masher/relay/*.class
(cd "$tmp" && zip -q app.apk classes.dex)
zipalign -f -p 4 "$tmp/app.apk" "$tmp/aligned.apk"
apksigner sign --ks "$key" --ks-pass env:RELAY_STORE_PASSWORD --v4-signing-enabled false --out "$tmp/Relay.apk" "$tmp/aligned.apk"
apksigner verify --print-certs "$tmp/Relay.apk"
mv "$tmp/Relay.apk" "${RELAY_APK:-Relay.apk}"
