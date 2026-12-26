#!/usr/bin/env bash
# テスト用の AVD（Pathly_Test_API36）を作り、落ち着いた状態をスナップショット（pathly_test）に保存する。
# run-instrumented.sh は毎回このスナップショットから起動する（保存はしない）。
#
#   .claude/skills/emulator-check/create-test-avd.sh image      # システムイメージを入れる（C: の SDK に 2GB ほど）
#   .claude/skills/emulator-check/create-test-avd.sh avd        # AVD を作る（あれば消して作り直す）
#   .claude/skills/emulator-check/create-test-avd.sh snapshot   # 冷えた状態から起動し、落ち着いたらスナップショットを保存する
#
# 手元の環境を変えるので、Claude は 1 つずつユーザーに確かめてから回す（image は SDK のライセンスも受け入れる）。作り直すとき（スナップショットから起動できない・
# エミュレータやイメージを更新した・テストが重い）は emulator-check の troubleshooting.md の「AVD とスナップショットを作る・作り直す」。
#
# - イメージは CI と同じ Play なしの google_apis（API 36・x86_64）、端末は使っているスマホと同じ pixel_10a（CI の profile も同じ）。
# - メモリ 6GB・6 コア。カメラ・音・使わないセンサーは切る（GPS と加速度センサーだけ残す）。
# - スナップショットの前に、アニメーションを切り、裏のコンパイル（bg-dexopt）を済ませ、load が下がるまで待つ。
# - avdmanager・sdkmanager は JDK 25 だと止まるので、Android Studio の JBR で動かす。
set -u
. "$(dirname "$0")/watch-lib.sh"
. "$(dirname "$0")/emulator-lib.sh"

export JAVA_HOME=${JAVA_HOME_FOR_SDK:-"C:/Program Files/Android/Android Studio/jbr"}
TOOLS="$SDK/cmdline-tools/latest/bin"
AVD_HOME=${ANDROID_AVD_HOME:-"$HOME/.android/avd"}
AVD_DIR="$AVD_HOME/$TEST_AVD.avd"

# config.ini の key を value にする（無ければ足す）。
set_ini() {
  local file="$AVD_DIR/config.ini"
  if grep -q "^$1=" "$file"; then
    sed -i "s|^$1=.*|$1=$2|" "$file"
  else
    echo "$1=$2" >> "$file"
  fi
}

case "${1:-}" in
  image)
    yes | "$TOOLS/sdkmanager.bat" "$TEST_IMAGE"
    ;;

  avd)
    if emulator_ready || tasklist 2> /dev/null | grep -qi '^qemu-system-x86_64'; then
      echo "エミュレータが動いている。止めてから回す（$ADB -s $SERIAL emu kill）。"
      exit 1
    fi
    if "$SDK/emulator/emulator" -list-avds 2> /dev/null | tr -d '\r' | grep -qx "$TEST_AVD"; then
      echo "$TEST_AVD を消して作り直す。"
      "$TOOLS/avdmanager.bat" delete avd -n "$TEST_AVD"
    fi
    # sdkmanager.bat は ; で引数を分けてしまうので / 区切りで渡し、avdmanager は ; 区切りしか読まないので直して渡す。
    echo no | "$TOOLS/avdmanager.bat" create avd -n "$TEST_AVD" -k "${TEST_IMAGE//\//;}" -d "$TEST_DEVICE" -p "$(cygpath -w "$AVD_DIR")" || exit 1
    set_ini hw.ramSize 6144M
    set_ini hw.cpu.ncore 6
    set_ini disk.dataPartition.size 6G
    set_ini hw.gpu.enabled yes
    set_ini hw.gpu.mode host
    set_ini hw.camera.back none
    set_ini hw.camera.front none
    set_ini hw.audioInput no
    set_ini hw.audioOutput no
    set_ini hw.gps yes
    set_ini hw.accelerometer yes
    for k in hw.accelerometer_uncalibrated hw.gyroscope hw.sensors.gyroscope_uncalibrated hw.sensors.magnetic_field \
      hw.sensors.magnetic_field_uncalibrated hw.sensors.orientation hw.sensors.proximity hw.sensors.light \
      hw.sensors.pressure hw.sensors.humidity hw.sensors.temperature hw.sensors.heading hw.sensors.heart_rate \
      hw.sensors.rgbclight hw.sensors.wrist_tilt hw.sensor.hinge hw.sensor.roll; do
      set_ini "$k" no
    done
    # 終わるときに既定のスナップショット（default_boot）を保存しない。テストは名前付きのスナップショットから起動する。
    set_ini fastboot.forceColdBoot no
    set_ini fastboot.forceFastBoot no
    set_ini showDeviceFrame no
    echo "作った: $AVD_DIR"
    ;;

  snapshot)
    # 別の worktree の確認（エミュレータ・gradle）が走っている間は、重くて落ち着かないので待つ。
    acquire_check_lock "create-test-avd snapshot"
    if emulator_ready || tasklist 2> /dev/null | grep -qi '^qemu-system-x86_64'; then
      echo "エミュレータが動いている。止めてから回す（$ADB -s $SERIAL emu kill）。"
      exit 1
    fi
    echo "$TEST_AVD を冷えた状態から起動する。"
    # 冷えた起動にして、終わるときにも保存しない（保存は下で名前を付けて 1 回だけ）。
    start_emulator -no-snapshot-load -no-snapshot-save || {
      echo "3 分で起動し終わらなかった。"
      exit 1
    }
    for k in window_animation_scale transition_animation_scale animator_duration_scale; do
      adb_e shell settings put global "$k" 0
    done
    adb_e shell settings put global verifier_verify_adb_installs 0  # adb で入れるたびの確かめを省く
    adb_e shell settings put global package_verifier_enable 0
    adb_e shell svc power stayon true                                # テスト中に画面が消えない
    adb_e shell settings put system screen_off_timeout 2147483647
    echo "裏のコンパイルを済ませる（数分かかる）。"
    ADB_TIMEOUT=900 adb_e shell cmd package bg-dexopt-job > /dev/null 2>&1 || true
    if ! wait_settled; then
      kill_emulator
      exit 1
    fi
    adb_e emu avd snapshot save "$TEST_SNAPSHOT" || exit 1
    echo "スナップショット $TEST_SNAPSHOT を保存した（起動してから $(emulator_uptime) 秒）。"
    kill_emulator
    ;;

  *)
    sed -n '2,8p' "$0"
    exit 2
    ;;
esac
