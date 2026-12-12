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
