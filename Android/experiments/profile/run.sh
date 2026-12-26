#!/bin/sh
set -eu
cd "$(dirname "$0")"
case "${1:-}" in
    collect) suite=CollectProfile ;;
    measure) suite=MeasureProfile ;;
    *) echo 'usage: ANDROID_SERIAL=... sh run.sh collect|measure' >&2; exit 2 ;;
esac
: "${ANDROID_SERIAL:?Use a dedicated, authorized test device}"
test "$(adb -s "$ANDROID_SERIAL" get-state)" = device
adb -s "$ANDROID_SERIAL" shell pm path com.nanahoshi.audioplayer.lab | grep '^package:' >/dev/null
exec ../../gradlew -p . connectedDebugAndroidTest --offline --no-configuration-cache \
    "-Pandroid.testInstrumentationRunnerArguments.class=com.nanahoshi.lab.$suite"
