#!/usr/bin/env bash
# PreToolUse（Bash・PowerShell の前）: gh pr create|edit・gh issue create のタイトル・本文・ラベルの形式を見る。
# 規則は scripts/check-conventions.mjs（git のフック・CI と同じ）。合わなければ終了コード 2 で止め、
# stderr の直し方が Claude に届く（→ docs/development/ai-practice.md の「止める段」）。
input=$(cat)
case "$input" in
  *"gh "* | *gh.exe*) ;;
  *) exit 0 ;; # gh を含まないコマンドは node を起こさずに通す
esac

. "$(dirname "$0")/lib.sh"
if ! ensure_node; then
  echo "gh の形式の検査のフックが動けなかった（node が見つからない）。docs/development/branch-and-pr.md を見て、タイトル・本文を自分で確かめる。" >&2
  exit 2
fi
printf '%s' "$input" | node "$(dirname "$0")/../../scripts/check-conventions.mjs" hook
