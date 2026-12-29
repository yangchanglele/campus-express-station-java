#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ ! -f classes/station/Main.class ]]; then
  bash scripts/build.sh
fi

exec java -Dfile.encoding=UTF-8 -cp "classes:lib/*" station.Main "$@"
