#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
[[ -f classes/station/WebServer.class ]] || bash scripts/build.sh
export STATION_WEB_ROOT="${STATION_WEB_ROOT:-web-workbench/web}"
export STATION_DATA_DIR="${STATION_DATA_DIR:-web-workbench/data}"
exec java -Dfile.encoding=UTF-8 -cp "classes:lib/*" station.WebServer "$@"
