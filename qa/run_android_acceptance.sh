#!/usr/bin/env bash
set -euo pipefail

reports=qa/build/android-acceptance
mkdir -p "$reports"

capture_reports() {
    local status=$?
    adb logcat -d -v time > "$reports/logcat.txt" 2>&1 || true
    if (( status != 0 )); then
        adb exec-out screencap -p > "$reports/failure.png" || true
    fi
}
trap capture_reports EXIT

adb logcat -c
adb install -r app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee "$reports/install.log"
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk 2>&1 | tee -a "$reports/install.log"
adb shell am instrument -w -r \
    com.local.htmlreader.test/com.local.htmlreader.AcceptanceInstrumentation \
    2>&1 | tee "$reports/instrumentation.log"

grep -Eq '^INSTRUMENTATION_CODE:[[:space:]]+-1[[:space:]]*$' "$reports/instrumentation.log"
grep -Eq '^webReaders passed[[:space:]]*$' "$reports/instrumentation.log"
grep -Eq '^pdfReaders passed[[:space:]]*$' "$reports/instrumentation.log"
