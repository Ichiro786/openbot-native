#!/usr/bin/env bash
# Runs on the CI emulator: installs the debug app and its tests, runs them against the phone fixture, and pulls
# the screenshots they took.
set -uo pipefail
apk_dir="$1"; out="$2"; link_file="$3"; baseline="${4:-}"; upgrade_link="${5:-}"
pkg=bot.openbot.nativeapp.debug
mkdir -p "$out"
adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
from=""
if [ -n "$baseline" ] && [ -f "$baseline/app-debug.apk" ] && [ -s "$upgrade_link" ]; then
  adb install -g "$baseline/app-debug.apk" > "$out/upgrade.txt" 2>&1
  from=$(adb shell dumpsys package "$pkg" | grep -m1 versionName | sed 's/.*versionName=//' | tr -d '\r ')
  paired=""
  for attempt in 1 2; do
    adb shell "am start -W -a android.intent.action.VIEW -d '$(cat "$upgrade_link")' $pkg" > /dev/null
    for _ in $(seq 1 45); do
      if adb shell run-as "$pkg" ls no_backup/vault.bin > /dev/null 2>&1; then paired=yes; break 2; fi
      sleep 2
    done
    adb shell am force-stop "$pkg"
  done
  [ -n "$paired" ] || { echo "the last release, $from, never saved a pairing" | tee -a "$out/upgrade.txt" "$out/instrument.txt"; exit 1; }
  sleep 5
  adb shell am force-stop "$pkg"
  echo "the last release, $from, paired; installing this build over it" >> "$out/upgrade.txt"
fi
adb install -r -g "$apk_dir/app-debug.apk" >> "$out/upgrade.txt" 2>&1 || { cat "$out/upgrade.txt"; exit 1; }
adb install -r -g "$apk_dir/app-debug-androidTest.apk"
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
if [ -n "$from" ]; then
  adb shell am instrument -w -r -e class bot.openbot.nativeapp.UpgradeTest -e upgradedFrom "$from" "$runner" | tee -a "$out/upgrade.txt"
  grep -q "^OK (1 test)" "$out/upgrade.txt" || { cp "$out/upgrade.txt" "$out/instrument.txt"; exit 1; }
fi
link=$(python3 -c "import base64,sys; print(base64.urlsafe_b64encode(open(sys.argv[1]).read().strip().encode()).decode().rstrip('='))" "$link_file")
adb shell am instrument -w -r -e notClass bot.openbot.nativeapp.UpgradeTest,bot.openbot.nativeapp.MotionTest -e pairLinkB64 "$link" "$runner" | tee "$out/instrument.txt"
if grep -q "^OK (" "$out/instrument.txt"; then
  adb shell am instrument -w -r -e class bot.openbot.nativeapp.MotionTest "$runner" | tee "$out/motion.txt"
  sed -n 's/^INSTRUMENTATION_STATUS: frames=//p' "$out/motion.txt" | tr -d '\r' > "$out/frames.txt"
  cat "$out/motion.txt" >> "$out/instrument.txt"
fi
adb exec-out run-as "$pkg" sh -c 'cd files/shots 2>/dev/null && tar cf - .' > "$out/shots.tar" || true
mkdir -p "$out/shots" && tar xf "$out/shots.tar" -C "$out/shots" 2>/dev/null; rm -f "$out/shots.tar"
adb logcat -d > "$out/logcat.txt" || true
{
  echo "== input method"
  adb shell ime list -s
  echo "default: $(adb shell settings get secure default_input_method)"
  echo "show with hard keyboard: $(adb shell settings get secure show_ime_with_hard_keyboard)"
  adb shell dumpsys input_method | grep -iE "inputshown|curMethodId|showRequested|curFocusedWindow" | head -20
  echo "== focus"
  adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp" | head -5
  echo "== browser requests the app sent (debug build)"
  grep -F "bot.openbot.nativeapp.browser" "$out/logcat.txt" | tail -80
  echo "== app and test log"
  grep -E "AndroidRuntime|TestRunner|bot\.openbot|InputMethod|ImeTracker" "$out/logcat.txt" | tail -120
} > "$out/diagnostics.txt" 2>&1
grep -q "FAILURES!!!\|INSTRUMENTATION_FAILED\|Process crashed" "$out/instrument.txt" && exit 1
grep -q "^OK (" "$out/instrument.txt"
