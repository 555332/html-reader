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
release=build/dist/JingYue-2.1.0-android.apk
package=com.local.htmlreader
if [[ -f "$release" ]]; then
    # Disposable CI emulator only. The fixture provider has its own test package.
    previous="$RUNNER_TEMP/JingYue-2.0.0-android.apk"
    curl --fail --location --retry 3 --max-time 120 -o "$previous" \
        https://github.com/555332/html-reader/releases/download/v2.0.0/JingYue-2.0.0-android.apk
    echo "35e2aabca2e68e91e9c94495386d91e3dae5da48c00bbf953ca97db3c84a7d67  $previous" | sha256sum -c -
    for apk in "$previous" "$release"; do
        "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --print-certs "$apk" > "$reports/$(basename "$apk").cert"
        grep -Fx 'Signer #1 certificate SHA-256 digest: b409906babad6dde8c6a0fbb319c8932f40c3fff85eec61e347cc7d5d3fb48db' "$reports/$(basename "$apk").cert"
    done
    adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb install "$previous" | tee "$reports/release-install.log"
    adb shell am start -W -n "$package/.MainActivity" -a android.intent.action.VIEW \
        -d content://com.local.htmlreader.acceptance/large.pdf -t application/pdf
    wait_for_pdf() {
        for i in {1..20}; do
            adb shell uiautomator dump /sdcard/window.xml >/dev/null || true
            adb exec-out cat /sdcard/window.xml > "$reports/$1.xml" || true
            if grep -q "PDF 第 $2 页" "$reports/$1.xml" && grep -q "$3%" "$reports/$1.xml"; then
                adb exec-out screencap -p > "$reports/$1.png"
                return 0
            fi
            sleep 1
        done
        return 1
    }
    wait_for_pdf release-first 1 100
    tap_control() {
        python - "$reports/$1.xml" "$2" <<'PY'
import re, subprocess, sys, xml.etree.ElementTree as ET
node, = (node for node in ET.parse(sys.argv[1]).iter('node')
         if sys.argv[2] in (node.get('content-desc'), node.get('text')))
x, y, right, bottom = map(int, re.findall(r'\d+', node.attrib['bounds']))
subprocess.run(['adb', 'shell', 'input', 'tap', str((x + right)//2), str((y + bottom)//2)], check=True)
PY
    }
    tap_control release-first 下一页
    wait_for_pdf release-next 2 100
    tap_control release-next 放大
    wait_for_pdf release-before-update 2 125
    sleep 1
    adb shell am force-stop "$package"
    adb install -r "$release" | tee "$reports/release-reinstall.log"
    adb shell am start -W -n "$package/.MainActivity"
    wait_for_pdf release-restored 2 125
    grep -q '第 2 / 160 页' "$reports/release-restored.xml"
    adb shell dumpsys meminfo "$package" > "$reports/release-memory.txt"
    echo "PASS signed 2.0.0 to 2.1.0 in-place update, shelf PDF at page 2/160 and 125% zoom"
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
