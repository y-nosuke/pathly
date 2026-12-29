#!/usr/bin/env bash
# 開発版（com.pathly.debug）を、入っているものに合わせた入れ方で端末に入れる（docs/development/parallel.md の「開発版の入れ替え」）。
#   .claude/skills/phone-check/install-dev.sh <adb のシリアル>               # 例: "$PHONE" / emulator-5554
#   .claude/skills/phone-check/install-dev.sh <adb のシリアル> --uninstall   # アンインストールが要るとき、ユーザーの OK を取ってから
#
# installed-dev.sh の見分けに従う:
#   0（祖先で DB を読める）・1（入っていない） → installDebug（データは残る）
#   3（祖先でないが DB が同じ）  → installDebug。versionCode が下がるなら assembleDebug → adb install -r -d（#254）
#   2（DB が違う・見分けられない）→ アンインストールしてから installDebug。データが消えるので、スマホでは --uninstall が無ければ
#                                   止まる（終了コード 5）。エミュレータ（emulator-*）のデータはテスト用なので聞かずに消す
#                                   （エミュレータでは 3 も同じく消して入れる）。
# 終了コード: 0 = 入れた / 4 = 開発版で記録中（上書きで記録が切れる。止めてもらってからやり直す） /
#             5 = アンインストールが要る（ユーザーの OK を取って --uninstall で再実行） / それ以外 = gradle・adb の失敗
# 入るのは作業ツリーの中身。スマホに頼む確認では、コミットした中身を入れる（未コミットの変更があれば知らせる）。
set -u
export MSYS_NO_PATHCONV=1
ADB=${ADB:-/c/Users/yoichi/AppData/Local/Android/Sdk/platform-tools/adb}
serial=${1:?adb のシリアルを渡す}
uninstall_ok=
[ "${2:-}" = --uninstall ] && uninstall_ok=1
case $serial in emulator-*) uninstall_ok=1 ;; esac

here=$(dirname "$0")
root=$(git rev-parse --show-toplevel) || exit 1
adb_s() { timeout "${ADB_TIMEOUT:-60}" "$ADB" -s "$serial" "$@"; }

if [ "$(adb_s shell dumpsys activity services com.pathly.debug 2> /dev/null | grep -c LocationTrackingService)" -gt 0 ]; then
  echo "開発版で記録中。上書きすると記録が切れるので、ユーザーに記録を止めてもらってからやり直す。"
  exit 4
fi

if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "注意: 未コミットの変更がある。入るのは作業ツリーの中身（スマホに頼む確認なら、コミットしてから入れる）。"
fi

"$here/installed-dev.sh" "$serial"
state=$?
# エミュレータのデータはテスト用なので、祖先でなければ DB が同じ（3）でも消して入れる（分かれ道を増やさない。parallel.md）
case $serial in emulator-*) [ "$state" = 3 ] && state=2 ;; esac

if [ "$state" = 2 ]; then
  if [ -z "$uninstall_ok" ]; then
    echo "アンインストールが要る（開発版のデータが消える）。ユーザーに OK を取ってから --uninstall を付けて再実行する。"
    echo "残したいものがあれば、先に開発版から書き出してもらう。入れた後は、リリース版の書き出しを開発版で読み込んでもらう。"
    exit 5
  fi
  echo "開発版をアンインストールする。"
  adb_s uninstall com.pathly.debug || exit $?
fi

cd "$root/android" || exit 1
if [ "$state" = 3 ]; then
  installed=$(adb_s shell dumpsys package com.pathly.debug 2> /dev/null | grep -oE 'versionCode=[0-9]+' | head -1 | cut -d= -f2)
  if [ -n "$installed" ] && [ "$installed" -gt "$(git rev-list --count HEAD)" ]; then
    echo "versionCode が下がるので、APK を作って版の巻き戻しを許して入れる。"
    ./gradlew assembleDebug --console=plain -q || exit $?
    adb_s install -r -d "$(cygpath -m "$PWD")/app/build/outputs/apk/debug/app-debug.apk" || exit $?
    echo "入れた: $(git log -1 --format='%h %s')"
    exit 0
  fi
fi
ANDROID_SERIAL=$serial ./gradlew installDebug --console=plain -q || exit $?
echo "入れた: $(git log -1 --format='%h %s')"
