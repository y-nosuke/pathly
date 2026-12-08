#!/usr/bin/env bash
# PostToolUse（Write・Edit の後）: 書いた Markdown を prettier で整形する。
# 失敗は握りつぶさず、終了コード 2 と stderr で Claude に知らせる（Claude が読んで自分で直せるように）。
# → docs/development/ai-practice.md の Harness Engineering

if ! command -v jq > /dev/null 2>&1; then
  echo "Markdown の整形のフックが動けなかった（jq が見つからない）。書いたのが .md なら npx --yes prettier --write <ファイル> を自分で打つ。" >&2
  exit 2
fi
if ! f=$(jq -r '.tool_input.file_path // .tool_response.filePath // empty' | tr -d '\r'); then
  echo "Markdown の整形のフックが入力を読めなかった。書いたのが .md なら npx --yes prettier --write <ファイル> を自分で打つ。" >&2
  exit 2
fi
case "$f" in
  *.md | *.mdx) ;;
  *) exit 0 ;;
esac

# Claude Desktop から呼ばれたフックの PATH には、fnm がシェルごとに足す node が無い。fnm の既定の版を足す。
if ! command -v npx > /dev/null 2>&1 && [ -n "${APPDATA:-}" ]; then
  d="$(cygpath "$APPDATA" 2> /dev/null)/fnm/aliases/default"
  [ -x "$d/npx" ] && PATH="$d:$PATH"
fi

if ! command -v npx > /dev/null 2>&1; then
  echo "Markdown を整形できなかった（フックの中で npx が見つからない）。npx --yes prettier --write \"$f\" を自分で打つ。" >&2
  exit 2
fi

if ! out=$(npx --yes prettier --write "$f" 2>&1); then
  echo "prettier が失敗した（$f）。直してから npx --yes prettier --write \"$f\" を打ち直す:" >&2
  echo "$out" | tail -20 >&2
  exit 2
fi
