#!/usr/bin/env bash
# スキルの description で、狙った頼みのときに起動するかを測る（docs/development/ai-practice.md の「Skill（#335）」）。
# 公式の skill-creator の run_eval.py を使う。run_eval.py は Windows では動かない（パイプを select で待つ）ので、WSL で回す。
#
#   wsl.exe -e bash -lc 'cd /mnt/d/root/opt/pathly && SKILL_CREATOR=<skill-creator の場所> scripts/skill-trigger-eval.sh phone-check'
#
# - 頼みは .claude/skills/<名前>/evals/trigger.json（should_trigger が true / false の 20 個ほど）。
# - pathly を一時フォルダに複製し、測る 1 本の本物だけを外して回す（本物が残ると、Claude が本物を選んだときに
#   「起動しなかった」と数えてしまう）。CLAUDE.md とほかのスキルは残す（紛らわしさを見るため）。
# - 1 つの頼みを RUNS 回（既定 3）投げ、半分以上で開けば起動した、とする。Claude が最初に使うツールで決め、
#   ツールが動く前に止めるので、gh・adb などが実際に動くことはない。
# - 1 つずつ回す（NUM_WORKERS 既定 1）。並べると、どの回も同じ .claude/commands に仮のスキルを置くため、
#   Claude が別の回の仮のスキル（説明は同じで名前だけ違う）を選び、「起動しなかった」と数えてしまう。
# - 結果（JSON）は標準出力。進み具合は標準エラー。
set -eu
skill=${1:?測るスキルの名前}
runs=${RUNS:-3}
model=${MODEL:-claude-opus-5-5}
workers=${NUM_WORKERS:-1}
sc=${SKILL_CREATOR:?skill-creator のフォルダ（SKILL.md と scripts/ があるところ）}
repo=$(cd "$(dirname "$0")/.." && pwd)

# run_eval.py は claude -p のエラー（使用量の上限など）も「起動しなかった」と数える。前と後に通るかを見る
# （途中で上限に当たると、そこから後の頼みがすべて 0 回になる）。
claude_ok() { claude -p "ok とだけ返して" --model "$model" --output-format json 2>/dev/null | grep -q '"is_error":false'; }
if ! claude_ok; then
  echo "claude -p が通らない（ログイン・使用量の上限・版を確かめる）" >&2
  exit 1
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
rsync -a --exclude .git --exclude build --exclude .gradle --exclude .kotlin --exclude node_modules \
  --exclude local.properties --exclude '.claude/worktrees' "$repo/" "$work/"
rm -rf "$work/.claude/skills/$skill"

cd "$work"
PYTHONPATH="$sc" python3 -m scripts.run_eval \
  --eval-set "$repo/.claude/skills/$skill/evals/trigger.json" \
  --skill-path "$repo/.claude/skills/$skill" \
  --runs-per-query "$runs" --model "$model" --timeout 90 --num-workers "$workers" --verbose > "$work/result.json"
cat "$work/result.json"
if ! claude_ok; then
  echo "終わった後に claude -p が通らない。途中で使用量の上限に当たった恐れがあり、結果は当てにならない" >&2
  exit 2
fi
