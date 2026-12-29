#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p classes/station/assets test-classes
javac --release 17 -encoding UTF-8 -cp "lib/*" -d classes src/station/*.java web-workbench/src/station/*.java
cp -f src/station/assets/* classes/station/assets/
javac --release 17 -encoding UTF-8 -cp "classes:lib/*" -d test-classes test/station/*.java web-workbench/test/station/*.java
echo "Build OK."
