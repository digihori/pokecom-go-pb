#!/bin/sh
set -eu

root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
case "${PLATFORM_NAME:?}" in
    iphonesimulator) target=IosSimulatorArm64; directory=iosSimulatorArm64 ;;
    iphoneos) target=IosArm64; directory=iosArm64 ;;
    *) echo "error: Unsupported iOS platform: $PLATFORM_NAME" >&2; exit 1 ;;
esac
case "${CONFIGURATION:?}" in
    Release) mode=Release; framework=releaseFramework ;;
    *) mode=Debug; framework=debugFramework ;;
esac

if [ -z "${JAVA_HOME:-}" ]; then
    JAVA_HOME=$(/usr/libexec/java_home -v '21+' 2>/dev/null) || {
        echo "error: Install JDK 21 or later or set JAVA_HOME for the Gradle launcher." >&2
        exit 1
    }
    export JAVA_HOME
fi

cd "$root"
./gradlew -PincludePlayer=false -PincludePlayerIos=true ":player-ios:link${mode}Framework${target}"
destination="${BUILT_PRODUCTS_DIR:?}/PBPlayerCore.framework"
mkdir -p "$destination"
rsync -a --delete "player-ios/build/bin/$directory/$framework/PBPlayerCore.framework/" "$destination/"
