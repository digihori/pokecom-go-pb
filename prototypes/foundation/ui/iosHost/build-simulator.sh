#!/bin/sh
set -eu
# A simulator-only UIKit host. Does not install certificates or change Xcode selection.
probe_root=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
framework_dir="$probe_root/ui/build/bin/iosSimulatorArm64/debugFramework"
app_dir="$probe_root/ui/build/iosHost/PBSessionProbe.app"
mkdir -p "$app_dir"
cp "$probe_root/ui/iosHost/Info.plist" "$app_dir/Info.plist"
probe_sdk=$(xcrun --sdk iphonesimulator --show-sdk-path)
xcrun swiftc -parse-as-library -sdk "$probe_sdk" -target arm64-apple-ios18.5-simulator \
  -F "$framework_dir" -framework SessionUIProbe -framework UIKit -framework Metal \
  -framework CoreText -framework CoreGraphics -framework QuartzCore -lc++ \
  "$probe_root/ui/iosHost/AppDelegate.swift" -o "$app_dir/PBSessionProbe"
echo "$app_dir"
