#!/usr/bin/env bash
set -euo pipefail

: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
manager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$manager" ]]; then manager="$(command -v sdkmanager)"; fi
"$manager" --sdk_root="$ANDROID_HOME" --licenses < <(yes) > /dev/null
"$manager" --sdk_root="$ANDROID_HOME" 'platforms;android-37.0' 'build-tools;35.0.0'

# AGP 8.10's release lint requires an integer API level in the platform metadata.
platforms="$ANDROID_HOME/platforms"
if [[ ! -f "$platforms/android-37/android.jar" ]]; then
    mkdir -p "$platforms/android-37"
    cp -R "$platforms/android-37.0/." "$platforms/android-37/"
    rm -f -- "$platforms/android-37/package.xml"
fi
for platform in android-37 android-37.0; do
    properties="$platforms/$platform/source.properties"
    sed -i -E 's/^AndroidVersion\.ApiLevel=37(\.0)?\r?$/AndroidVersion.ApiLevel=37/' "$properties"
    grep -qx 'AndroidVersion.ApiLevel=37' "$properties"
done
