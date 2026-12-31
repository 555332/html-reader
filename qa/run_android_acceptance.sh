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

sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
echo "Android reader acceptance API $sdk"
test "$sdk" -ge 35

adb logcat -c
release=build/dist/JingYue-2.0.0-android.apk
package=com.local.htmlreader
if [[ -f "$release" ]]; then
    # Disposable CI emulator only. The fixture provider has its own test package.
    adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb install -r "$release" | tee "$reports/release-install.log"
    adb shell am start -W -n "$package/.MainActivity" -a android.intent.action.VIEW \
        -d content://com.local.htmlreader.acceptance/large.pdf -t application/pdf
    wait_for_pdf() {
        for i in {1..20}; do
            adb shell uiautomator dump /sdcard/window.xml >/dev/null || true
            adb exec-out cat /sdcard/window.xml > "$reports/$1.xml" || true
            if grep -q 'PDF 第 1 页' "$reports/$1.xml"; then
                adb exec-out screencap -p > "$reports/$1.png"
                return 0
            fi
            sleep 1
        done
        return 1
    }
    wait_for_pdf release-first
    adb shell dumpsys meminfo "$package" > "$reports/release-memory.txt"
    adb shell am force-stop "$package"
    adb install -r "$release" | tee "$reports/release-reinstall.log"
    adb shell am start -W -n "$package/.MainActivity"
    wait_for_pdf release-restored
    echo "Signed APK reopened the imported 160-page PDF after reinstall"
    adb uninstall "$package"
fi
adb install -r -t app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee "$reports/install.log"
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk 2>&1 | tee -a "$reports/install.log"
adb shell am instrument -w -r \
    com.local.htmlreader.test/com.local.htmlreader.AcceptanceInstrumentation \
    2>&1 | tee "$reports/instrumentation.log"

grep -Eq '^INSTRUMENTATION_CODE:[[:space:]]+-1[[:space:]]*$' "$reports/instrumentation.log"
grep -Eq '^webReaders passed[[:space:]]*$' "$reports/instrumentation.log"
grep -Eq '^pdfReaders passed[[:space:]]*$' "$reports/instrumentation.log"
