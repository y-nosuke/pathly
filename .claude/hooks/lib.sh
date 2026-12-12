#!/usr/bin/env bash
# フック（.claude/hooks/・.githooks/）から source する共通部分。

# Claude Desktop から呼ばれたフックや GUI の git の PATH には、fnm がシェルごとに足す node が無い。
# node・npx が見つからなければ、fnm の既定の版を PATH に足す。見つかれば 0、無ければ 1。
ensure_node() {
  if ! command -v node > /dev/null 2>&1 && [ -n "${APPDATA:-}" ]; then
    local d
    d="$(cygpath "$APPDATA" 2> /dev/null)/fnm/aliases/default"
    [ -x "$d/node" ] || [ -x "$d/node.exe" ] && PATH="$d:$PATH"
  fi
  command -v node > /dev/null 2>&1
}

# package.json で固定した prettier を探し、その本体（prettier.cjs）のパスを PRETTIER_JS に入れる（node "$PRETTIER_JS" で呼ぶ）。
#   find_prettier <checkout の中のディレクトリ>
# その checkout の node_modules、無ければ本体（最初の worktree）の node_modules を見る。worktree ごとに npm ci しなくてよいように。
# 版は完全一致で比べる（package.json は範囲でなく固定の版。.npmrc の save-exact）。入っている版が package.json の版と違うもの（npm ci し忘れ）は使わない。見つかれば 0。無ければ 1 で、PRETTIER_ERROR に直し方を入れる。
find_prettier() {
  local top main want="" d have
  top=$(git -C "${1:-.}" rev-parse --show-toplevel 2> /dev/null) || top=$(pwd)
  main=$(git -C "$top" worktree list --porcelain 2> /dev/null | sed -n '1s/^worktree //p')
  for d in "$top" "$main"; do
    [ -n "$d" ] && [ -f "$d/package.json" ] || continue
    want=$(sed -n 's/^ *"prettier": *"\([^"]*\)".*/\1/p' "$d/package.json" | head -1)
    [ -n "$want" ] && break
  done
  if [ -z "$want" ]; then
    PRETTIER_ERROR="package.json に prettier の版が無い。"
    return 1
  fi
  for d in "$top" "$main"; do
    [ -n "$d" ] && [ -f "$d/node_modules/prettier/package.json" ] || continue
    have=$(sed -n 's/^ *"version": *"\([^"]*\)".*/\1/p' "$d/node_modules/prettier/package.json" | head -1)
    if [ "$have" = "$want" ]; then
      PRETTIER_JS="$d/node_modules/prettier/bin/prettier.cjs"
      return 0
    fi
  done
  PRETTIER_ERROR="prettier $want（package.json で固定した版）が入っていない。リポジトリの直下（本体か、この worktree）で npm ci を打つ。"
  return 1
}
