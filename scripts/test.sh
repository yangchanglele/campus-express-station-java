#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ ! -f test-classes/station/StationTest.class ]]; then
  ./scripts/build.sh
fi

java -Dfile.encoding=UTF-8 -Djava.awt.headless=true -cp "test-classes:classes:lib/*" station.StationTest
if [[ "${1:-}" != "--headless" ]]; then
  java -Dfile.encoding=UTF-8 -cp "test-classes:classes:lib/*" station.GuiTest
fi
echo "All tests passed."
