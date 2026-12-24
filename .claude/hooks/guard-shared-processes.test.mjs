// guard-shared-processes.sh のテスト。node --test .claude/hooks/guard-shared-processes.test.mjs
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { dirname } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const dir = dirname(fileURLToPath(import.meta.url));

function decide(command) {
  const r = spawnSync("bash", ["guard-shared-processes.sh"], {
    cwd: dir,
    input: JSON.stringify({ tool_input: { command } }),
    encoding: "utf8",
  });
  assert.equal(r.status, 0, r.stderr);
  return r.stdout ? JSON.parse(r.stdout).hookSpecificOutput.permissionDecision : "pass";
}

const cases = {
  deny: [
    "./gradlew installDebug",
    "cd android && ./gradlew installDebug -q",
    "./gradlew -p android :app:installDebug",
    "android/gradlew -p android installDebug",
    "timeout 300 ./gradlew installDebug",
    "JAVA_HOME=/x ./gradlew installDebug",
    ".\\gradlew.bat installDebug",
    "Set-Location android; & .\\gradlew.bat installDebug",
    "echo a\n./gradlew assembleDebug installDebug",
    "ANDROID_SERIAL= ./gradlew installDebug",
    'ANDROID_SERIAL="" ./gradlew installDebug',
    "./gradlew :installDebug",
    "./gradlew \\\n  connectedDebugAndroidTest",
    ".\\gradlew.bat `\r\n  installDebug",
    'bash -c "./gradlew installDebug"',
    "if true; then ./gradlew installDebug; fi",
    'GRADLE_OPTS="-Xmx1g -Dx=1" ./gradlew installDebug',
    "./gradlew uninstallDebug",
    "./gradlew connectedDebugAndroidTest",
    "ANDROID_SERIAL=adb-phone ./gradlew connectedDebugAndroidTest",
  ],
  pass: [
    "ANDROID_SERIAL=emulator-5554 ./gradlew installDebug",
    'ANDROID_SERIAL="$PHONE" ./gradlew installDebug',
    "$env:ANDROID_SERIAL = 'emulator-5554'; .\\gradlew.bat installDebug",
    "ANDROID_SERIAL=emulator-5554 ./gradlew connectedDebugAndroidTest",
    ".claude/skills/emulator-check/run-build.sh installDebug",
    ".claude/skills/phone-check/install-dev.sh adb-phone",
    "./gradlew assembleDebug",
    "./gradlew testDebugUnitTest; echo installDebug",
    'grep -rn "./gradlew installDebug" docs',
    'git commit -m "素の ./gradlew installDebug を止める"',
  ],
  ask: ["./gradlew --stop"],
};

for (const [want, commands] of Object.entries(cases))
  for (const command of commands)
    test(`${want}: ${command}`, () => assert.equal(decide(command), want));
