#!/usr/bin/env bash
# Builds one signed release APK per Android version, from Android 10 to Android 17.
#
# Each APK is the same app; what differs is the Android version it declares it was built for
# (its "target"). Every one of them installs on Android 10 and newer.
#
# Usage:
#   ./build-all.sh              # all versions
#   ./build-all.sh 15 16 17     # only these
#
# Signing: set VOLTRACE_SIGNING_PROPS to a properties file with storeFile, storePassword,
# keyAlias and keyPassword. If unset, ../keys/voltrace-release.properties is used when it exists.
# Failing that, the Android debug key is used (fine for testing, not for publishing).
# Set VOLTRACE_VERSION=1.2 to build a different version number.
# Output goes to the dist/ folder.
set -u
cd "$(dirname "$0")"

SIGNING_PROPS="${VOLTRACE_SIGNING_PROPS:-../keys/voltrace-release.properties}"
if [ -f "$SIGNING_PROPS" ]; then
    echo "Signing with the release key described in $SIGNING_PROPS"
    SIGNING_ARGS=("-PsigningProps=$(cd "$(dirname "$SIGNING_PROPS")" && pwd)/$(basename "$SIGNING_PROPS")")
else
    DEBUG_KEY="$HOME/.android/debug.keystore"
    [ -f "$DEBUG_KEY" ] || { echo "No signing properties and no debug keystore found." >&2; exit 1; }
    echo "No release key found: signing with the Android debug key (testing only)."
    SIGNING_ARGS=(
        "-Pandroid.injected.signing.store.file=$DEBUG_KEY"
        "-Pandroid.injected.signing.store.password=android"
        "-Pandroid.injected.signing.key.alias=androiddebugkey"
        "-Pandroid.injected.signing.key.password=android"
    )
fi

api_for() {
    case "$1" in
        10) echo 29 ;; 11) echo 30 ;; 12) echo 31 ;; 13) echo 33 ;;
        14) echo 34 ;; 15) echo 35 ;; 16) echo 36 ;; 17) echo 37 ;;
        *) echo "" ;;
    esac
}

# Version: VOLTRACE_VERSION, or else the default written in app/build.gradle.kts.
VERSION="${VOLTRACE_VERSION:-$(sed -n 's/.*?: *"\([0-9][0-9.]*\)".*/\1/p' app/build.gradle.kts | head -1)}"
VERSIONS="${*:-10 11 12 13 14 15 16 17}"
mkdir -p dist
failed=""

for android in $VERSIONS; do
    api="$(api_for "$android")"
    [ -n "$api" ] || { echo "Unknown Android version: $android" >&2; failed="$failed $android"; continue; }
    echo "== Android $android (API $api) =="
    if ./gradlew assembleRelease "-PtargetApi=$api" "-PappVersion=$VERSION" \
        -x lintVitalRelease -x lintVitalAnalyzeRelease -x lintVitalReportRelease \
        "${SIGNING_ARGS[@]}" --console=plain -q; then
        cp app/build/outputs/apk/release/app-release.apk "dist/Voltrace-$VERSION-android$android.apk"
    else
        echo "Build for Android $android failed." >&2
        failed="$failed $android"
    fi
done

echo
ls -l dist/*.apk 2>/dev/null
[ -z "$failed" ] || { echo "Failed: Android$failed" >&2; exit 1; }
