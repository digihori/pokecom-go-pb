#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -z "${JAVA_HOME:-}" && -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
./gradlew -PincludePlayer=false -PincludeWeb=true :web-converter:localDist
exec python3 -u -m http.server "${PORT:-8765}" --bind 127.0.0.1 --directory web-converter/build/local
