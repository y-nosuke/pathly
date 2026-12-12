#!/usr/bin/env bash
# Room のスキーマ（android/app/schemas/**/N.json）のうち、もうある版のファイルが書き換わっていないかを見る。
#
#   scripts/check-room-schemas.sh               # origin/main と比べる（コミット済みの差分と、作業ツリーの両方）
#   scripts/check-room-schemas.sh <比べる先>    # 例: scripts/check-room-schemas.sh main
#
# エンティティを変えて PathlyDatabase.VERSION を上げずにコンパイルすると、Room は今の版の N.json を
# 新しい形で上書きする。build もテストも通るが、その版の端末はマイグレーションが走らず起動で落ちる
# （CLAUDE.md の「守ること」・docs/designs/testing.md の「DAO・マイグレーション（androidTest）」）。
# gradle の後に呼ぶ（コンパイルで上書きされた分も拾うため）。run-build.sh と CI の build から呼ぶ。
#
# 見るのは identityHash（Room がテーブル・列・索引から作る）。変わった・ファイルが消えた → 落とす（終了コード 1）。
# Room を上げて JSON の書き方だけが変わったとき（identityHash は同じ）は通す。
set -u

base="${1:-origin/main}"
root="$(git rev-parse --show-toplevel)" || exit 2
cd "$root" || exit 2
dir="android/app/schemas"

if ! mb="$(git merge-base HEAD "$base" 2>/dev/null)"; then
  echo "check-room-schemas: 比べる先 $base が見つからない（git fetch origin をしてから回す）" >&2
  exit 2
fi

hash_of() { grep -o '"identityHash": *"[0-9a-f]*"' | grep -o '[0-9a-f]\{32\}'; }

bad=()
# merge-base と作業ツリーを比べる（コミット済み・未コミットの両方）。足しただけ（A）は見ない。
while IFS=$'\t' read -r status path _; do
  case "$status" in
    D) bad+=("$path（消えた）") ;;
    M | R*)
      old="$(git show "$mb:$path" | hash_of)"
      new="$( [ -f "$path" ] && hash_of < "$path")"
      [ "$old" != "$new" ] && bad+=("$path（identityHash $old → ${new:-なし}）")
      ;;
  esac
done < <(git diff --no-renames --name-status "$mb" -- "$dir")

[ ${#bad[@]} -eq 0 ] && exit 0

echo "Room のスキーマの、もうある版のファイルが書き換わっている（$base と比べて）:"
printf '  %s\n' "${bad[@]}"
cat <<'EOF'
版を上げずにエンティティを変えてコンパイルすると、今の版の N.json が上書きされる。その版の端末では
マイグレーションが走らず、起動で落ちる。直し方:
  1. 書き換わったファイルを戻す: git checkout origin/main -- <上のファイル>
  2. android/app/src/main/java/com/pathly/data/local/PathlyDatabase.kt の VERSION を 1 つ上げる（コンパイルの前に）
  3. DatabaseMigrations に MIGRATION_<前の版>_<新しい版> を書き、ALL_MIGRATIONS に足す
  4. コンパイルし直すと、新しい版の N.json ができる（それをコミットする）
理由: CLAUDE.md の「守ること」、docs/designs/testing.md の「DAO・マイグレーション（androidTest）」
EOF
exit 1
