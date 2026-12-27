#!/bin/bash
# Runs KeystoreDeviceKeysTest on an emulator and touches its fingerprint sensor whenever the system's prompt is up:
# a real BiometricPrompt, a real Keystore, an emulated finger.
#
#     tools/device-keys-test.sh emulator-5554
#
# The emulator needs Android 12 or later, a screen lock and one enrolled fingerprint, the emulator's finger 1
# (Settings, "Fingerprint", then `adb -s <serial> emu finger touch 1` until it is added). The APK is built and installed
# by Gradle; the tests that need a prompt are skipped without a fingerprint, so the script fails when none ran.
set -euo pipefail

serial=${1:?usage: tools/device-keys-test.sh <emulator serial>}
[[ $serial == emulator-* ]] || { echo "an emulator only, not a phone: $serial" >&2; exit 2; }
cd "$(dirname "$0")/.."

device() { adb -s "$serial" "$@"; }

touch_prompts() {
    while true; do
        # The last of the test's marks: "hold" while the prompt must stay unanswered.
        mark=$(device logcat -d -v raw -s KeystoreDeviceKeysTest:I | grep -xE 'hold|release' | tail -1 || true)
        if [[ $mark != hold ]] && device shell dumpsys window windows | grep -q 'BiometricPrompt'; then
            device emu finger touch 1 >/dev/null
            sleep 0.3
            device emu finger remove >/dev/null
        fi
        sleep 0.5
    done
}

ANDROID_SERIAL=$serial ./gradlew :hubkit-android:installDebugAndroidTest
device logcat -c
touch_prompts &
toucher=$!
trap 'kill $toucher 2>/dev/null || true' EXIT

out=$(device shell am instrument -w -r -e class familyhub.hubkit.android.KeystoreDeviceKeysTest \
    familyhub.hubkit.android.test/androidx.test.runner.AndroidJUnitRunner)
grep -E 'INSTRUMENTATION_STATUS: (test|stack)=|INSTRUMENTATION_STATUS_CODE|^OK|^FAILURES|^Tests run' <<<"$out" || true
device logcat -d -v raw -s KeystoreDeviceKeysTest:I
grep -q '^OK (' <<<"$out" || exit 1
# -4 is a failed assumption: a test that was skipped proves nothing.
if grep -q 'INSTRUMENTATION_STATUS_CODE: -4' <<<"$out"; then
    echo "skipped tests: is a fingerprint enrolled on $serial?" >&2
    exit 1
fi
