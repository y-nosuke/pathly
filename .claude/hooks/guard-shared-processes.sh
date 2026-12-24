#!/usr/bin/env bash
# PreToolUse（Bash・PowerShell の前）: ほかの worktree のセッションも使う gradle・java・順番待ちのロックを止める・消すコマンドは、
# 許可を聞く（ask）。./gradlew --stop はこの PC の gradle のデーモンをすべて止め、ロックを消すと別の確認と同時に走る
# （docs/development/parallel.md の「考え方」）。スクリプトの中の --stop（run-build.sh の見張り）はコマンドの文字に出ないので対象外。
# 素の gradle で端末に入れる・消すコマンドは拒む（deny）。端末を選ばないと、つないでいる端末の全部（Wi-Fi のスマホも）が相手になる。
#   install…・uninstall… : ANDROID_SERIAL=<端末> が同じコマンドに無ければ拒む
#   connected…           : 終わると開発版をデータごと消すので、ANDROID_SERIAL=emulator-… が無ければ拒む（スマホを名指ししても拒む）
# どちらも、使うスクリプトの中の gradlew はコマンドの文字に出ないので対象外。
input=$(cat)
if command -v jq > /dev/null 2>&1; then
  cmd=$(printf '%s' "$input" | jq -r '.tool_input.command // empty' 2> /dev/null) || cmd=$input
else
  cmd=$input # jq が無ければ入力の JSON をそのまま見る（説明文に当たって余計に聞くことはある）
fi

# gradlew がコマンドとして打たれている所（行の頭・;・&・|・括弧の後。前に変数や timeout などが付いてよい）だけを見る。
# grep やコミットメッセージの中の「gradlew installDebug」には当てない。
# 行の継続（bash の \\、PowerShell の `）は 1 行につないでから見る（grep は 1 行ずつ見るため）。
joined=${cmd//$'\r'/}
joined=${joined//\\$'\n'/ }
joined=${joined//\`$'\n'/ }
gradle_task() {
  printf '%s' "$joined" | grep -Eq "(^|[;&|({]|-l?c[[:space:]]+[\"'])[[:space:]]*([A-Za-z_][A-Za-z0-9_]*=(\"[^\"]*\"|'[^']*'|[^[:space:]]*)[[:space:]]+|(timeout|env|bash|sh|nohup|time|command|exec|then|do|else|!)[[:space:]]+|-?[0-9]+[smh]?[[:space:]]+)*[\"']?[^[:space:];&|\"']*gradlew(\.bat)?[\"']?[[:space:]]([^;&|]*[[:space:]])?[\"']?:?(app:)?($1)"
}
# bash の VAR=値 と、PowerShell の $env:VAR = '値'（= の前後に空白があってよい）
serial_is() {
  printf '%s' "$joined" | grep -Eq "(ANDROID_SERIAL=|env:ANDROID_SERIAL[[:space:]]*=[[:space:]]*)[\"']?$1"
}
deny=
if gradle_task 'connected[A-Z]' && ! serial_is 'emulator-'; then
  deny="素の connected… は、つないでいるスマホの開発版をデータごと消す。.claude/skills/emulator-check/run-instrumented.sh を使う（エミュレータだけで回る）。"
elif gradle_task '(un)?install[A-Z]' && ! serial_is '[^][:space:];&|"'\'']'; then
  deny="端末を選ばない install…・uninstall… は、つないでいる端末の全部（Wi-Fi のスマホも）が相手になる。エミュレータは .claude/skills/emulator-check/run-build.sh installDebug、スマホは .claude/skills/phone-check/install-dev.sh <シリアル>（コミットしてから）を使う。"
fi
if [ -n "$deny" ]; then
  if command -v jq > /dev/null 2>&1; then
    jq -n --arg r "$deny" '{hookSpecificOutput: {hookEventName: "PreToolUse", permissionDecision: "deny", permissionDecisionReason: $r}}'
  else
    printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny","permissionDecisionReason":"%s"}}\n' "$deny"
  fi
  exit 0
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
