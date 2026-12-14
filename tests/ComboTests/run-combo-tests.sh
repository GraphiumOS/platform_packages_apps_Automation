#!/bin/bash
# Builds, installs and runs the Automation combo test on a running emulator, then pulls
# the TSV report.
#
#   ./run-combo-tests.sh                       all phases
#   ./run-combo-tests.sh -e triggers wifi_state,call -e actions wifi
#   ./run-combo-tests.sh -e class com.android.automation.tests.AutomationComboTest#test3_conditions
#   ./run-combo-tests.sh -e skip_time true     skip the slow time-of-day trigger
#   NO_BUILD=1 ./run-combo-tests.sh ...        reuse the last build
#
# Extra arguments are passed to `am instrument`.
set -euo pipefail

TOP=${ANDROID_BUILD_TOP:-$(cd "$(dirname "$0")/../../../../.." && pwd)}
PKG=com.android.automation.tests
OUT_DIR=${OUT_DIR:-$PWD}

cd "$TOP"
set +u
source build/envsetup.sh >/dev/null
lunch sdk_phone64_x86_64 cur userdebug >/dev/null
set -u

if [ -z "${NO_BUILD:-}" ]; then
    m AutomationComboTests AutomationComboDummyApp
fi

APK=$(find "$ANDROID_PRODUCT_OUT/testcases/AutomationComboTests" "$ANDROID_PRODUCT_OUT/data" \
        -name AutomationComboTests.apk 2>/dev/null | head -1)
[ -n "$APK" ] || { echo "AutomationComboTests.apk not found" >&2; exit 1; }

DUMMY=$(find "$ANDROID_PRODUCT_OUT" "$TOP/out/target/common" -name AutomationComboDummyApp.apk \
        2>/dev/null | head -1)

adb wait-for-device
adb install -r -g "$APK"
if [ -n "$DUMMY" ]; then
    adb push "$DUMMY" /data/local/tmp/AutomationComboDummyApp.apk >/dev/null
else
    echo "warning: AutomationComboDummyApp.apk not found; the package trigger will be skipped" >&2
fi
adb shell rm -f "/sdcard/Android/data/$PKG/files/automation-combo-report.tsv"

# The emulator console (used to fake incoming calls and SMS) needs this token.
ARGS=()
TOKEN_FILE="$HOME/.emulator_console_auth_token"
if [ -s "$TOKEN_FILE" ]; then
    ARGS+=(-e console_token "$(cat "$TOKEN_FILE")")
    SERIAL=$(adb get-serialno)
    ARGS+=(-e console_port "${SERIAL#emulator-}")
fi

set +e
adb shell am instrument -w -r "${ARGS[@]}" "$@" \
    "$PKG/androidx.test.runner.AndroidJUnitRunner"
RC=$?
set -e

REPORT="$OUT_DIR/automation-combo-report.tsv"
adb pull "/sdcard/Android/data/$PKG/files/automation-combo-report.tsv" "$REPORT" >/dev/null \
    && echo "Report: $REPORT" \
    && echo && cut -f1,4 "$REPORT" | tail -n +2 | sort | uniq -c
exit $RC
