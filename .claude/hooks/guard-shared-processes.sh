#!/usr/bin/env bash
# PreToolUse（Bash・PowerShell の前）: ほかの worktree のセッションも使う gradle・java・順番待ちのロックを止める・消すコマンドは、
# 許可を聞く（ask）。./gradlew --stop はこの PC の gradle のデーモンをすべて止め、ロックを消すと別の確認と同時に走る
# （docs/development/parallel.md の「考え方」）。スクリプトの中の --stop（run-build.sh の見張り）はコマンドの文字に出ないので対象外。
input=$(cat)
if command -v jq > /dev/null 2>&1; then
  cmd=$(printf '%s' "$input" | jq -r '.tool_input.command // empty' 2> /dev/null) || cmd=$input
else
  cmd=$input # jq が無ければ入力の JSON をそのまま見る（説明文に当たって余計に聞くことはある）
fi

reason=
if printf '%s' "$cmd" | grep -Eq 'gradlew(\.bat)?[^|;&]*[[:space:]]--stop'; then
  reason="./gradlew --stop は、この PC の gradle のデーモンをすべて止める（別の worktree のビルドも落ちる）"
elif printf '%s' "$cmd" | grep -Eiq '(taskkill[^|;&]*java|stop-process[^|;&]*java|pkill[^|;&]*java|killall[^|;&]*java)'; then
  reason="java のプロセスを止めると、別の worktree の gradle・テストも止まる"
elif printf '%s' "$cmd" | grep -Eiq '(^|[[:space:];&|(])(rm|rmdir|remove-item|del|ri|rd)[[:space:]][^|;&]*pathly-check\.lock'; then
  reason="順番待ちのロック（pathly-check.lock）を消すと、別の worktree の確認と同時に走る"
fi
[ -z "$reason" ] && exit 0

msg="${reason}。持ち主を確かめ（.git/pathly-check.lock/owner）、ユーザーの OK を取ってから。"
if command -v jq > /dev/null 2>&1; then
  jq -n --arg r "$msg" '{hookSpecificOutput: {hookEventName: "PreToolUse", permissionDecision: "ask", permissionDecisionReason: $r}}'
else
  printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"ask","permissionDecisionReason":"%s"}}\n' "$msg"
fi
exit 0
