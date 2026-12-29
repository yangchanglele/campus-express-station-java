#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Tests use temporary local settings and in-memory H2. Never use an operator's gateways.
while IFS='=' read -r k _; do
  if [[ $k == STATION_* ]]; then unset "$k"; fi
done < <(env)
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS JDK_JAVAC_OPTIONS
[[ -f test-classes/station/WebServerTest.class ]] || bash scripts/build.sh
test_home="$(mktemp -d)"
trap 'rmdir "$test_home" 2>/dev/null || true' EXIT
run_test() {
  java -Dfile.encoding=UTF-8 "-Duser.home=$test_home" -Djava.awt.headless="$1" -cp "test-classes:classes:lib/*" "station.$2"
}
run_test true StationTest
run_test true WebServerTest
if [[ "${1:-}" != "--headless" ]]; then
  run_test false GuiTest
fi
echo "All requested regression tests passed."
