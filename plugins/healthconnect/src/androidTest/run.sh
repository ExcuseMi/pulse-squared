#!/usr/bin/env bash
# The Health Connect round trip, by hand, on an emulator with Health Connect (Android 14+), never on a real phone:
#   ANDROID_SERIAL=emulator-5580 GRADLE=./gradlew plugins/healthconnect/src/androidTest/run.sh
# Writes made-up data with the plugin's classes, in an app without any read permission like the real one, reads it back as the same and as another app, deletes it, uninstalls.
set -euo pipefail
cd "$(dirname "$0")/../../../.."
: "${ANDROID_SERIAL:?set it to the emulator}"
[[ $ANDROID_SERIAL == emulator-* ]] || { echo "emulators only"; exit 1; }
export ANDROID_SERIAL
adb=${ADB:-$ANDROID_HOME/platform-tools/adb}
base=io.github.excusemi.pulsesquared.hctest
apks=$(mktemp -d)
for a in writer reader; do
  ${GRADLE:-./gradlew} -q :healthconnect:assembleDebugAndroidTest -PhcTestApp=$base.$a $([ $a = writer ] && echo -PhcWriteOnly)
  cp plugins/healthconnect/build/outputs/apk/androidTest/debug/*.apk "$apks/$a.apk"
done
day=$(date -d '12 days ago' +%F)
fail=0
step() { # app test writer [daily]
  echo "== $1: $2"
  local out
  out=$("$adb" shell am instrument -w -e day "$day" -e writer "$3" -e daily "${4:-no}" -e class "io.github.excusemi.pulsesquared.plugin.healthconnect.RoundTripTest#$2" "$base.$1/androidx.test.runner.AndroidJUnitRunner")
  grep -q '^OK (1 test)' <<<"$out" || { fail=1; echo "$out" | head -30; }
}
state() { "$adb" shell dumpsys activity processes | grep -E "ProcessRecord\{[^}]*$base.writer|^ +(#|PERS|Proc).*$base.writer/|Proc # .*$base.writer" | sed "s/^/BACKGROUND STATE $1: /" || echo "BACKGROUND STATE $1: no process"; }
background() { # the closed app reads its own three records from a job
  echo "== writer: background read from a job"
  "$adb" shell input keyevent KEYCODE_HOME
  sleep 3
  state before
  "$adb" shell cmd jobscheduler run -f $base.writer 7
  sleep 3
  state during
  for i in {1..20}; do "$adb" logcat -d -s HcRoundTrip:I -v raw | grep -q "^BACKGROUND JOB: records" && break; sleep 1; done
  "$adb" logcat -d -s HcRoundTrip:I -v raw | grep "^BACKGROUND JOB" || true
  "$adb" logcat -d -s HcRoundTrip:I -v raw | grep -q "^BACKGROUND JOB: records Success(3)" || fail=1
}
cleanup() {
  for a in writer reader; do step $a clean none || true; "$adb" uninstall $base.$a || true; done
  rm -rf "$apks"
}
trap cleanup EXIT
for a in writer reader; do "$adb" install -r -t "$apks/$a.apk"; done
"$adb" logcat -c
step reader insertForProof none
step writer readOwnOnly $base.reader
step writer scheduleBackgroundRead none
background
"$adb" shell pm revoke $base.writer android.permission.health.WRITE_HEART_RATE
step writer readRefused none refused
"$adb" shell pm grant $base.writer android.permission.health.WRITE_HEART_RATE
step writer clean none
step reader clean none
step writer write none
step reader readAsAnotherApp $base.writer
step writer versions none
step writer dailyHeartRateFromBefore none
step reader anotherAppsHeartRate none yes
step reader workoutHeartRateAsAnotherApp $base.writer yes
step writer replaceDailyHeartRate none
step reader workoutHeartRateAsAnotherApp $base.writer no
step writer reinstalledWithHeartRate none
step writer writesWithoutALook none
step writer oneWriterThroughATimeZoneChange none
step writer westAndBack none
step reader anotherAppsHeartRate none no
step reader workoutHeartRateAsAnotherApp $base.writer no
step writer correctBeforeReinstall none
"$adb" uninstall $base.writer && "$adb" install -t "$apks/writer.apk"
step writer correctAfterReinstall none
step reader readAsAnotherApp $base.writer
step reader rideInManyRecords none
step writer insertStepDistance none
step reader stepDistanceOverTheRide $base.writer
"$adb" logcat -d -s HcRoundTrip:I -v raw
[ $fail = 0 ] && echo "ROUND TRIP OK" || echo "ROUND TRIP FAILED"
exit $fail
