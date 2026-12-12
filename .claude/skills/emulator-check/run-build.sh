#!/usr/bin/env bash
# push 前の確認（または渡したタスク）を見張り付きで回す。
#   .claude/skills/emulator-check/run-build.sh                 # 整形・ユニットテスト・androidTest のコンパイル（PRE_PUSH_TASKS）
#   .claude/skills/emulator-check/run-build.sh spotlessCheck --rerun-tasks
#   .claude/skills/emulator-check/run-build.sh build           # 全部入り（lint・release・R8 も。手元だと 30 分ほど）
# lint・release 版・APK の組み立ては CI の build（必須チェック）に任せる（docs/designs/testing.md の「CI と push 前のゲート」）。
# ログが WATCH_STALL_MIN 分（既定 10）増えなければ止まったとみなし、gradle を止めて終了コード 124 で終える。
# それ以外は gradle の終了コードのまま。
# 引数なしのときは、先に scripts/spec-test-map.mjs で仕様を指すコメントの切れを見る（切れていれば終了コード 1）。
# 引数なしで gradle が通ったら、scripts/check-room-schemas.sh で Room のスキーマの上書きを見る（上書きされていれば終了コード 1）。
# 引数なしで全部通ったら、始めたときの作業ツリーの中身を「通した印」に残す。git の pre-push が、push するコミットと
# 印を比べる（scripts/check-conventions.mjs の checkBuilt。未コミットのまま回してから、コミットして push してよい）。
# 別の worktree で run-build.sh・run-instrumented.sh が走っていれば、終わるまで待ってから始める
# （LOCK_WAIT_MIN 分（既定 15）待っても順番が来なければ、何を待っているかを出して終了コード 123。ユーザーに聞く）。
# 引数なしのときは、始めに parallel-check.sh で並行の決まり（DB を変える Issue は 1 つ・2 本まで）を見る（警告だけ）。
set -u
. "$(dirname "$0")/watch-lib.sh"

stall_handler() {
  local task
  task=$(last_task)
  stop_gradle
  echo "ビルドが止まった（${WATCH_STALL_MIN} 分ログが進まない。最後のタスク: ${task:-不明}）。gradle を止めた。"
  return 124
}

PRE_PUSH_TASKS="spotlessCheck testDebugUnitTest compileDebugAndroidTestKotlin"
pre_push=
# shellcheck disable=SC2086
if [ $# -eq 0 ]; then
  pre_push=1
  set -- $PRE_PUSH_TASKS
  # 仕様（docs/specs）の見出しを指すコメントが切れていないか（数秒。CI の build でも見る）
  root="$(git rev-parse --show-toplevel)"
  # 並行の決まり（別の worktree も DB を変えている・動いている worktree が 2 つを超える）。警告だけで止めない
  "$root/.claude/skills/start-issue/parallel-check.sh" || true
  spec_map="$root/scripts/spec-test-map.mjs"
  node "$spec_map" > /dev/null || {
    node "$spec_map" | sed -n '/指し先が/,$p'
    exit 1
  }
  # 形式の検査（scripts/check-conventions.mjs）のテスト（1 秒ほど。CI の conventions でも見る）
  node --test "$root/scripts/check-conventions.test.mjs" > /dev/null 2>&1 || {
    node --test "$root/scripts/check-conventions.test.mjs" 2>&1 | sed -n '/failing tests/,$p'
    exit 1
  }
  # 通した印に残す中身は、gradle の前に取る（回している間に書き換えたものは印に入れない）
  built_tree=$(node "$root/scripts/check-conventions.mjs" build-tree) || built_tree=
fi
acquire_check_lock "run-build $*"
start_gradle "$@"
watch_gradle
code=$?
[ -n "${STALLED:-}" ] && exit "$code"
tail -5 "$WATCH_LOG"
# 版を上げずにコンパイルして、今の版の schemas/N.json が上書きされていないか（CI の build でも見る）
if [ -n "$pre_push" ] && [ "$code" -eq 0 ]; then
  "$(git rev-parse --show-toplevel)/scripts/check-room-schemas.sh" || code=1
fi
if [ -n "$pre_push" ] && [ "$code" -eq 0 ] && [ -n "$built_tree" ]; then
  node "$root/scripts/check-conventions.mjs" record-build "$built_tree"
fi
echo "exit=$code"
exit "$code"
