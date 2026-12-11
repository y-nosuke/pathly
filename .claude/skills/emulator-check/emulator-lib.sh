# shellcheck shell=bash
# エミュレータを起動・停止する共通部分（run-instrumented.sh・create-test-avd.sh から、watch-lib.sh の後に source する）。
#
# テストは専用の AVD（TEST_AVD）を、落ち着いた状態で保存したスナップショット（TEST_SNAPSHOT）から起動して回す。
# 作り方・作り直すときは create-test-avd.sh の先頭と emulator-check の SKILL.md。

TEST_AVD=${TEST_AVD:-Pathly_Test_API36}
TEST_SNAPSHOT=${TEST_SNAPSHOT:-pathly_test}
TEST_IMAGE="system-images/android-36/google_apis/x86_64" # CI（android-build.yml）と同じ Play なしの google_apis
TEST_DEVICE=pixel_10a                                    # 使っているスマホ（Pixel 10a）。CI の profile も同じ

# 落ち着いたとみなす 1 分の load average と、待つ上限（分）。
SETTLE_LOAD=${SETTLE_LOAD:-2.0}
SETTLE_MAX_MIN=${SETTLE_MAX_MIN:-15}

emulator_ready() {
  [ "$(adb_e shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = "1" ]
}

kill_emulator() {
  adb_e emu kill > /dev/null 2>&1 || true
  sleep 5
  # emu kill も効かないほど固まっているとき。使っている AVD は 1 つだけなので名前で止める。
  taskkill /F /IM qemu-system-x86_64.exe > /dev/null 2>&1 || true
}

# エミュレータを起動し、起動し終えるまで待つ（3 分）。引数はエミュレータに足すオプション。
start_emulator() {
  "$SDK/emulator/emulator" -avd "$TEST_AVD" -no-audio -no-boot-anim "$@" > /dev/null 2>&1 &
  disown
  local i
  for i in $(seq 1 36); do
    sleep 5
    emulator_ready && return 0
  done
  return 1
}

# 起動してからの秒数。スナップショットから起動すると、保存したときの続きになる（落ち着くまで待ってから保存するので大きい）。
emulator_uptime() {
  adb_e shell cat /proc/uptime 2> /dev/null | awk '{ printf "%d", $1 }'
}

# 1 分の load average が SETTLE_LOAD を下回るまで待つ。SETTLE_MAX_MIN 分で下がらなければ 1 を返す。
wait_settled() {
  local i load
  for i in $(seq 1 $((SETTLE_MAX_MIN * 4))); do
    load=$(adb_e shell cat /proc/loadavg 2> /dev/null | awk '{ print $1 }')
    if [ -n "$load" ] && awk -v l="$load" -v t="$SETTLE_LOAD" 'BEGIN { exit !(l < t) }'; then
      echo "落ち着いた（load $load）。"
      return 0
    fi
    [ $((i % 4)) = 0 ] && echo "落ち着くのを待っている（load ${load:-?}、$((i / 4)) 分）。"
    sleep 15
  done
  echo "${SETTLE_MAX_MIN} 分待っても落ち着かなかった（load ${load:-?}）。"
  return 1
}
