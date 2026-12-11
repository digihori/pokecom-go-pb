# Building and testing

Run terminal commands from the repository root unless noted.

### Atelier on macOS

Double-click `run.command` or run it from the repository root:

```sh
./run.command
```

The script finds JBR or JDK 21, builds the current source, and launches Atelier. The first build requires an internet connection. If `JAVA_HOME` points to JDK 21, the script uses it. You can also invoke the script from another working directory.

### Player on Android

Open the repository in Android Studio and configure Android SDK 36 and JDK 21 for Gradle. After syncing, select the `player-android` run configuration, choose an emulator or device, and click Run. To build an APK from a terminal, run:

```sh
./gradlew -PincludePlayer=true :player-android:assembleDebug
```

### Player on iOS

Open `player-ios/PokecomPBPlayer.xcodeproj` in Xcode, select the **Pokecom PB Player** scheme and an iPhone simulator, then click Run. Xcode builds the Kotlin/Native framework. If Xcode cannot find a JDK for Gradle, set `JAVA_HOME` in a terminal and start the build with `xcodebuild`.

To build for the iOS simulator on an Apple Silicon Mac, run this from the repository root:

```sh
xcodebuild -project player-ios/PokecomPBPlayer.xcodeproj \
  -scheme 'Pokecom PB Player' -configuration Debug \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath player-ios/build/xcode CODE_SIGNING_ALLOWED=NO build
```

To run on a device, select a team under **Signing & Capabilities** in Xcode.

## Development

Set `JAVA_HOME` to JBR or JDK 21 and run:

```sh
./gradlew verify
./gradlew :desktop-app:run
```

Build the earlier technical prototype separately in `prototypes/foundation`.

## macOS distribution build

```sh
./gradlew :desktop-app:packageReleaseDmg
```

The DMG is written to `desktop-app/build/compose/binaries/main-release/dmg/Pokecom-PB-Atelier-0.1.8.dmg`. The app's public version is `0.1.8`, and its macOS bundle build number is `9`. See the [historical DMG verification procedure (Japanese)](implementation-i6b.md).

Use hyphens instead of spaces in downloadable release filenames, including ZIP, tar.gz, and DMG files. Include the public version and the target OS and architecture when naming assets on GitHub Releases.

The installed app directory, application bundle, and launcher use `Pokecom-PB-Atelier` in their paths. The app window and Dock use the display name Pokecom PB Atelier.

## Windows and Linux installers

Build on the target OS with JDK 21 available for packaging. On Windows, run `gradlew.bat -PincludePlayer=false :desktop-app:packageReleaseMsi`. On Debian or Ubuntu, install `dpkg` and `fakeroot` and run `./gradlew -PincludePlayer=false :desktop-app:packageReleaseDeb`. Installers are written to the `msi` and `deb` directories under `desktop-app/build/compose/binaries/main-release/`.

Windows and Linux install the application as `PokecomPBAtelier`. The Linux package identifier remains `pokecom-pb-atelier`. The Windows MSI contains an embedded Japanese language transform (1041), with English as the default. To verify automatic selection, open the same MSI normally on Windows with Japanese and English display languages. CI additionally runs a silent installation with the Japanese transform selected explicitly.

## Developer ID signing and notarization

Install a Developer ID Application certificate and its private key on the build Mac. Set `PB_MAC_SIGNING_IDENTITY` to the name and team ID after `Developer ID Application: `. For a dedicated keychain, set `PB_MAC_SIGNING_KEYCHAIN` to its path. Without a signing identity the build uses an ad-hoc signature.

Create a notarytool keychain profile once, using an app-specific password when prompted.

```sh
xcrun notarytool store-credentials pb-notary --apple-id 'APPLE_ACCOUNT_EMAIL' --team-id 'TEAM_ID'
```

Build and notarize the app first. Then package the already stapled app and notarize the DMG.

```sh
export PB_MAC_SIGNING_IDENTITY='NAME (TEAM_ID)'
./gradlew :desktop-app:createReleaseDistributable
python3 tools/notarize-macos.py \
  'desktop-app/build/compose/binaries/main-release/app/Pokecom-PB-Atelier.app'
./gradlew :desktop-app:packageReleaseDmg -x :desktop-app:createReleaseDistributable
python3 tools/notarize-macos.py \
  desktop-app/build/compose/binaries/main-release/dmg/Pokecom-PB-Atelier-0.1.8.dmg
```

Use `--profile` to select an existing notarytool profile and `--keychain` if the profile is in a dedicated keychain. If a submission is still processing when the wait times out, rerun the same command with `--submission-id` and the printed ID. The script staples the accepted ticket and checks Gatekeeper. Generate the distribution checksum after stapling.

### GitHub Actions approval

Run [Build Release Packages](../../.github/workflows/desktop-packages.yml) from GitHub Actions on `main`, or push an allowed version tag. One run starts the Windows MSI and Linux DEB builds and requests approval for macOS signing through the repository's `macos-signing` environment.

In **Settings → Environments → macos-signing**, set the repository owner as a required reviewer, allow them to approve their own runs, disable administrator bypass, and restrict deployments to the `main` branch and individual release tags that you explicitly allow. Store these secrets in that environment.

| Secret | Value |
| --- | --- |
| `MACOS_CERTIFICATE_P12_BASE64` | Base64 of the password-protected Developer ID Application certificate and private key |
| `MACOS_CERTIFICATE_PASSWORD` | Password for the PKCS#12 file |
| `MACOS_SIGNING_IDENTITY` | Certificate name after `Developer ID Application: ` |
| `MACOS_NOTARY_APPLE_ID` | Apple Account email for notarization |
| `MACOS_NOTARY_TEAM_ID` | Developer team ID |
| `MACOS_NOTARY_PASSWORD` | Apple Account app-specific password |

Review the source ref and workflow before approving the job. The job creates a temporary keychain, signs and notarizes the app and DMG, and uploads the DMG as a workflow artifact.

The run lists `atelier-windows-x64`, `atelier-linux-amd64`, and `atelier-macos` as individual artifacts for local verification.

For release builds, all three jobs build the same version-tag commit. After the Windows MSI, Linux DEB, and signed and notarized macOS DMG jobs pass, the workflow attaches the three installers directly to the matching GitHub Release. It creates a draft when the release does not exist. Publish the draft when it is ready. Reruns add missing installers and keep existing assets with the same filename.

To complete or rebuild a release for an existing version, run the workflow from `main` and enter the version in **release_tag** (for example, `v0.1.8`). Leave **windows_only** and **msi_fixture** off. The workflow checks out the tagged application source and requests approval for the macOS signing job through the usual environment. A manual run with **release_tag** empty builds artifacts without attaching them to a release.

## Player documentation bundled with the apps

Edit the English and Japanese Help, About, and Privacy Policy Markdown files in [player-content](../player-content). The Android and iOS builds bundle those files and the root MIT license.

## VS Code連携の開発時確認

- `./gradlew :desktop-app:run` で Atelier を起動し、ファイルメニューのLOADから `examples/first-edition.bas` を開く。実行状態ウィンドウでは、読み込み時点のソースと実行位置を確認できる。
- `./gradlew :desktop-app:packageReleaseDmg` で macOS 用の開発用 DMG を生成する。生成物は [既存の DMG 検証手順](implementation-i6b.md) で確認できる。
- VS Code の開発用ウィンドウを `code --extensionDevelopmentPath="$(pwd)/vscode-extension" "$(pwd)/examples"` で開く。ユーザー設定の `pokecomPb.atelierExecutable` に、DMG からコピーしたアプリまたは `:desktop-app:createDistributable` で生成したアプリの `Contents/MacOS/Pokecom-PB-Atelier` の絶対パスを設定する。
- 保存済みソースを開き、コマンドパレットで「Pokecom PB: 保存済みソースを実行」を選ぶ。「Pokecom PB LCD」出力に固定字形の LCD と入力待ちが出る。「Pokecom PB: INPUTに応答」「Pokecom PB: 実行終了」で操作する。診断は「問題」にも出る。実行中にエディタで編集すると、現在のバッファに対する実行位置表示は消える。

Apple Silicon上のiOS共通セッションは `./gradlew -PcheckPlayerIos=true :pb-session:iosSimulatorArm64Test` で検証できます。
