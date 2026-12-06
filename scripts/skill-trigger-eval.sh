#!/usr/bin/env bash
# スキルの description で、狙った頼みのときに起動するかを測る（docs/development/ai-practice.md の「Skill（#335）」）。
# 公式の skill-creator の run_eval.py を使う。run_eval.py は Windows では動かない（パイプを select で待つ）ので、WSL で回す。
#
#   wsl.exe -e bash -lc 'cd /mnt/d/root/opt/pathly/.claude/worktrees/<名前> && MODEL=claude-opus-5-5 SKILL_CREATOR=<skill-creator の場所> scripts/skill-trigger-eval.sh phone-check'
#
# - 測るのは、このスクリプトがあるチェックアウトの中身（未コミットの変更を含む）。description を worktree で
#   直したなら、その worktree で回す（main で回すと、直す前の description を測ってしまう）。
# - MODEL は普段の開発で使うモデル。前の値と比べるときは同じモデルで回す。
# - 頼みは .claude/skills/<名前>/evals/trigger.json（should_trigger が true / false の 20 個ほど）。
# - チェックアウトを一時フォルダに複製し、測る 1 本の本物だけを外して回す（本物が残ると、Claude が本物を選んだときに
#   「起動しなかった」と数えてしまう）。CLAUDE.md とほかのスキルは残す（紛らわしさを見るため）。
#   複製も git のリポジトリにし、ブランチ・未コミットの変更・最近のコミットを元と揃える（Claude は git の状態を見て
#   動きを変えることがある）。外した 1 本は git の差分に出ないようにする。
# - 1 つの頼みを RUNS 回（既定 3）投げ、半分以上で開けば起動した、とする。Claude が最初に使うツールで決め、
#   ツールが動く前に止めるので、gh・adb などが実際に動くことはない。
# - 1 つずつ回す（NUM_WORKERS 既定 1）。並べると、どの回も同じ .claude/commands に仮のスキルを置くため、
#   Claude が別の回の仮のスキル（説明は同じで名前だけ違う）を選び、「起動しなかった」と数えてしまう。
# - run_eval.py は API のエラーも「起動しなかった」と数える。claude の出力を控え、1 回でもエラーがあれば
#   結果を出したうえで 2 で終わる（その値は当てにしない）。
# - 結果（JSON）は標準出力。進み具合は標準エラー。
set -eu
skill=${1:?測るスキルの名前}
model=${MODEL:?使うモデル（普段の開発と同じもの。例: claude-opus-5-5）}
sc=${SKILL_CREATOR:?skill-creator のフォルダ（SKILL.md と scripts/ があるところ）}
runs=${RUNS:-3}
workers=${NUM_WORKERS:-1}
repo=$(cd "$(dirname "$0")/.." && pwd)
evals="$repo/.claude/skills/$skill/evals/trigger.json"
if [ ! -f "$evals" ]; then
  echo "$evals が無い（測る頼みを先に用意する）" >&2
  exit 1
fi

# 使用量の上限などで通らないまま回すと、全部「起動しなかった」になり、使用量も無駄になる。
claude_ok() { claude -p "ok とだけ返して" --model "$model" --output-format json 2>/dev/null | grep -q '"is_error":false'; }
if ! claude_ok; then
  echo "claude -p が通らない（ログイン・使用量の上限・版を確かめる）" >&2
  exit 1
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
work="$tmp/repo"

# 複製: 同じコミットを取り出し、作業中に変えた・足した・消したファイルだけを重ねる。
# 元の状態は Windows の git（git.exe）で見る。WSL の git は、worktree の .git が指す Windows のパス（D:/...）を
# 読めず、Windows のチェックアウトの改行（CRLF）と実行権も全部「変更」に見えてしまう。
wrepo=$(wslpath -w "$repo")
# git.exe は Windows のプロセスで、入力を渡しておくと読み込んでしまうので、/dev/null をつなぐ。
wgit() { git.exe -C "$wrepo" "$@" < /dev/null | tr -d '\r'; }
branch=$(wgit branch --show-current)
commit=$(wgit rev-parse HEAD)
git clone -q --shared --no-checkout "$(wslpath -u "$(wgit rev-parse --path-format=absolute --git-common-dir)")" "$work"
git -C "$work" config core.autocrlf input
git -C "$work" config core.fileMode false
git -C "$work" checkout -q --detach "$commit"
if [ -n "$branch" ]; then git -C "$work" checkout -q -B "$branch"; fi
git.exe -C "$wrepo" status --porcelain -z --untracked-files=all --no-renames < /dev/null | while IFS= read -r -d '' entry; do
  f=${entry:3}
  case "$f" in .claude/worktrees/* | */) continue ;; esac
  if [ -f "$repo/$f" ]; then
    mkdir -p "$(dirname "$work/$f")"
    cp "$repo/$f" "$work/$f"
  else
    rm -f "$work/$f"
  fi
done
# git の外にあって、Claude の動きに関わるもの
[ -f "$repo/.claude/settings.local.json" ] && cp "$repo/.claude/settings.local.json" "$work/.claude/"
git -C "$work" update-index -q --refresh || true
git -C "$work" ls-files -z ".claude/skills/$skill" | (cd "$work" && xargs -0 -r git update-index --skip-worktree)
rm -rf "$work/.claude/skills/$skill"

# claude の出力を控えるための差し替え。exec で本物に置き換わるので、run_eval.py が止めるとき本物が止まる。
real_claude=$(command -v claude)
log="$tmp/claude.log"
mkdir "$tmp/bin"
cat > "$tmp/bin/claude" <<EOF
#!/usr/bin/env bash
exec "$real_claude" "\$@" > >(tee -a "$log")
EOF
chmod +x "$tmp/bin/claude"

# python に -m ではなくパスで渡す（-m だと複製の scripts/ が skill-creator の scripts/ とぶつかりうる）。
(cd "$work" && PATH="$tmp/bin:$PATH" PYTHONPATH="$sc" python3 "$sc/scripts/run_eval.py" \
  --eval-set "$evals" --skill-path "$repo/.claude/skills/$skill" \
  --runs-per-query "$runs" --model "$model" --timeout 90 --num-workers "$workers" --verbose) > "$tmp/result.json"
cat "$tmp/result.json"
echo "モデル: $model / 1 つの頼みあたり $runs 回" >&2

errors=$(grep -cE '"is_error":true|"error":"' "$log" || true)
if [ "$errors" -gt 0 ]; then
  echo "測っている途中で claude のエラーの出力が $errors 行あった（使用量の上限・混雑など）。エラーの回も「起動しなかった」と数えているので、結果は当てにならない" >&2
  exit 2
fi
