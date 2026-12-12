#!/usr/bin/env bash
# SessionStart: この worktree と本体の .claude/settings.local.json に許可（permissions）が溜まっていれば、Claude に知らせる。
# 許可の画面で「次から聞かない」を押すと、Claude Code はそこに書く。許可は共有の .claude/settings.json 1 か所にまとめる
# （→ docs/development/ai-practice.md の「許可の棚卸し」）。標準出力は、セッションの始めに Claude が読む文脈に入る。
here=${CLAUDE_PROJECT_DIR:-$(git rev-parse --show-toplevel 2> /dev/null)}
[ -n "$here" ] || exit 0
here=$(git -C "$here" rev-parse --show-toplevel 2> /dev/null || echo "$here") # 本体の行と同じ形（D:/...）にそろえる
main=$(git -C "$here" worktree list --porcelain 2> /dev/null | sed -n '1s/^worktree //p')

count() {
  # permissions の allow・ask・deny の行の数。jq が無ければ「"Bash(」などの行を数える
  if command -v jq > /dev/null 2>&1; then
    jq '[.permissions // {} | (.allow // []), (.ask // []), (.deny // []) | .[]] | length' "$1" 2> /dev/null || echo 0
  else
    grep -cE '^[[:space:]]*"[A-Za-z_]+(\(|")' "$1" 2> /dev/null || echo 0
  fi
}

found=
for dir in "$here" ${main:+"$main"}; do
  f="$dir/.claude/settings.local.json"
  [ -f "$f" ] || continue
  n=$(count "$f")
  [ "${n:-0}" -gt 0 ] && found="$found\n- $f（$n 行）"
  [ "$dir" = "$main" ] && break
done
[ -z "$found" ] && exit 0

printf '%s' "settings.local.json に許可が溜まっている:"
printf '%b\n' "$found"
echo "最初の返事でユーザーにこのことを伝え、棚卸しを持ちかける（残すものは .claude/settings.json へ移し、ほかは捨てて {} にする）。"
echo "手順は docs/development/ai-practice.md の「許可の棚卸し」。棚卸しは今の作業の PR に入れてよい（開発の決まりの書き足しの例外）。"
exit 0
