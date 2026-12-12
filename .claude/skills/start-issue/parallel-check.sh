#!/usr/bin/env bash
# 並行作業の決まり（docs/development/parallel.md の「並べ方の決まり」）を、worktree を見比べて確かめる。警告だけで、いつも終了コード 0。
#   .claude/skills/start-issue/parallel-check.sh      # run-build.sh（引数なし）が始めに呼ぶ
#
# - この worktree と別の worktree の両方が DB を変えている → 警告（DB を変える Issue は同時に 1 つだけ）
#   DB を変えている = origin/main との分かれ目から、PathlyDatabase.VERSION か android/app/schemas/ が変わっている（未コミットも見る）。
# - 動いている worktree（本体を除き、origin/main より先のコミットか未コミットの変更がある）が 2 つを超える → 警告
#   手つかずで残った worktree は数えない。
set -u

DB_FILE=android/app/src/main/java/com/pathly/data/local/PathlyDatabase.kt
SCHEMAS=android/app/schemas
BASE=origin/main

here=$(git rev-parse --show-toplevel) || exit 0
main=$(git worktree list --porcelain | sed -n '1s/^worktree //p')
git rev-parse --verify -q "$BASE" > /dev/null || exit 0

db_version() { sed -n 's/^ *const val VERSION = \([0-9]*\).*/\1/p'; }

# 動いているか（先のコミットか、未コミットの変更がある）
active() {
  local wt=$1
  [ "$(git -C "$wt" rev-list --count "$BASE..HEAD" 2> /dev/null || echo 0)" -gt 0 ] && return 0
  [ -n "$(git -C "$wt" status --porcelain --untracked-files=no 2> /dev/null)" ]
}

# DB を変えているか（分かれ目と比べて、版か schemas が違う。作業ツリーの今の中身で見る）
changes_db() {
  local wt=$1 mb
  mb=$(git -C "$wt" merge-base "$BASE" HEAD 2> /dev/null) || return 1
  [ -n "$(git -C "$wt" diff --name-only "$mb" -- "$SCHEMAS" 2> /dev/null)" ] && return 0
  [ -n "$(git -C "$wt" ls-files --others --exclude-standard -- "$SCHEMAS" 2> /dev/null)" ] && return 0
  [ "$(git -C "$wt" show "$mb:$DB_FILE" 2> /dev/null | db_version)" != "$(db_version < "$wt/$DB_FILE" 2> /dev/null)" ]
}

label() {
  local b
  b=$(git -C "$1" branch --show-current 2> /dev/null)
  echo "${b:-（ブランチなし）}（$1）"
}

others=()
while read -r wt; do
  [ "$wt" = "$main" ] && continue
  [ -d "$wt" ] || continue
  active "$wt" && others+=("$wt")
done < <(git worktree list --porcelain | sed -n 's/^worktree //p')

if [ "$here" != "$main" ] && changes_db "$here"; then
  for wt in "${others[@]}"; do
    [ "$wt" = "$here" ] && continue
    if changes_db "$wt"; then
      echo "警告: DB のスキーマを変えているブランチが、別の worktree にもある: $(label "$wt")"
      echo "  DB を変える Issue は同時に 1 つだけ（docs/development/parallel.md の「並べ方の決まり」）。ユーザーに伝え、どちらを先にするか決める。"
    fi
  done
fi

if [ "${#others[@]}" -gt 2 ]; then
  echo "警告: 動いている worktree が ${#others[@]} つある（同時に進めるのは 2 本まで。docs/development/parallel.md）:"
  for wt in "${others[@]}"; do echo "  - $(label "$wt")"; done
  echo "  終わったものはアーカイブする。並べ続けるかはユーザーに聞く。"
fi
exit 0
