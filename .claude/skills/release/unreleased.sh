#!/usr/bin/env bash
# 前のタグから後の feat・fix の PR を数え、リリースの基準に当たるかを出す。
# 基準は docs/designs/release.md の「いつ出すか」。使い方: unreleased.sh [数える先（既定 origin/main）]
set -euo pipefail

MAX_COUNT=10
MAX_DAYS=7
PATTERN='(feat|fix)(\([^)]*\))?!?: '

ref=${1:-origin/main}
git fetch -q --tags origin main || echo "※ fetch できなかった。手元の内容で数える" >&2
tag=$(git describe --tags --abbrev=0 --match 'v*' "$ref")

# main に入ったマージコミットは、本文の 1 行目が PR のタイトル。古い順に「時刻<TAB>タイトル」にする
merged=$(git log --first-parent --merges --reverse --format='@%ct%n%b' "$tag..$ref" |
  awk '/^@/ { t = substr($0, 2); next } t != "" && NF { print t "\t" $0; t = "" }' |
  { grep -E $'\t'"$PATTERN" || true; })

count=0
days=0
if [ -n "$merged" ]; then
  count=$(printf '%s\n' "$merged" | wc -l | tr -d ' ')
  oldest=$(printf '%s\n' "$merged" | head -1 | cut -f1)
  days=$((($(date +%s) - oldest) / 86400))
fi

echo "前のタグ: $tag"
echo "未リリースの feat・fix: $count 件（基準 $MAX_COUNT 件）"
echo "最初の 1 件のマージから: $days 日（基準 $MAX_DAYS 日）"
[ -z "$merged" ] || printf '%s\n' "$merged" | cut -f2 | sed 's/^/  - /'

# 作業中のブランチで引数なしなら、この PR がマージされた後の件数も出す。
# PR があればそのタイトルで、まだ無ければコミットの件名で見る。grep -q は pipefail の下で誤るので使わない
if [ $# -eq 0 ] && [ -n "$(git log --no-merges --format=%h "$ref..HEAD")" ]; then
  titles=$(gh pr view --json title --jq .title 2>/dev/null || git log --no-merges --format=%s "$ref..HEAD")
  if printf '%s\n' "$titles" | grep -E "^$PATTERN" >/dev/null; then
    count=$((count + 1))
    echo "このブランチをマージすると: $count 件"
  fi
fi

if [ "$count" -ge "$MAX_COUNT" ] || [ "$days" -ge "$MAX_DAYS" ]; then
  echo "判定: 基準に当たる。リリースを提案する"
else
  echo "判定: 基準に当たらない"
fi
