# macOS・配布物の技術検証（段取り6）

検証日: 2026-11-29。段取り5は実操作の確認を持ち越して一旦完了とし、段取り6は「まずはmacのみ」の方針に絞って実施した。Windows／Linux／Android／iOSの追加検証は今回の対象外。iPhone実機の保留は継続する。

## 結果

| 対象 | 確認結果 |
| --- | --- |
| 実行環境 | macOS 27.2.1（26B131）、Apple Silicon arm64 |
| JVM・PC試験 | 共通56件＋PCアダプター2件＝58件、失敗・エラー・スキップ0 |
| 通常版アプリ | 同梱Javaによる起動、共通スモーク4項目、BASIC実行、デバッグ窓の再表示5回に成功 |
| Releaseアプリ | ProGuard適用後も同じ検査に成功。JBR Keyboardサービスも利用可能 |
| 通常版／Release DMG | イメージ検査、読取専用マウント、中のアプリを取り出した起動検査に成功。マウント解除済み |
| 別フォルダでの実行 | 日本語・空白を含む一時パス、作業ディレクトリ変更、外部Java設定を外した条件で成功 |
| 最低OSメタデータ | LSMinimumSystemVersionを13.0へ設定。macOS 13での実行は未検証 |
| 署名 | 通常・Releaseともad hoc署名のdeep／strict検査に成功 |
| 公開配布の信頼検査 | Gatekeeperは拒否。Developer ID署名・Apple公証は未実施 |

58件は選択済みの仕様・候補・入力試験。元bignum除算の既知失敗試験を含む全テスト成功という意味ではない。配布検査はこれと別に、通常アプリ・Releaseアプリ・通常DMG・Release DMGの4経路を確認した。前段5の実キー・実コントローラ操作は未確認のまま。

## 配布物の構成

技術試作名はPBSessionProbe、版はjpackage用の1.0.0、bundle IDは`org.digihori.pb.sessionprobe.desktop`。製品名Pokecom PB Atelierの正式リリース番号・アプリIDを決定したものではない。

- 通常アプリ：約144MiB、DMG約75.6MiB。
- Releaseアプリ：約127MiB、DMG約59.8MiB。
- JBR 21.0.11をアプリ内に含む。起動時のjava.homeが同梱runtimeを指すことを検査。
- 現在の成果物はarm64。Intel用アプリの作成・起動は未評価。

バイナリとDMGはbuild配下のローカル成果物とし、リポジトリには検証用コード・設定・集計・ログを保存する。サイズ・SHA-256の正確な値は[集計](../../prototypes/foundation/results/macos-distribution-summary.json)を参照。

## 今回修正した点

### 最低macOSの表示

従来のjpackage既定値は10.13だった。[Compose 1.12.2の公式対応条件](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html)はmacOS 13 arm64のため、配布設定とInfo.plistを13.0へ合わせた。宣言を合わせたことと、macOS 13上で全機能が動くことは別。実行確認は手元の27.2.1に限る。

### ProGuard後のJBR API

通常アプリではKeyboardサービスが使えたが、当初のReleaseでは利用不可となった。JBRはサービス定義・メソッド・注釈を実行時に調べるため、通常の到達可能性だけでは縮小されるメンバーがある。

`ui/compose-desktop.pro`で`com.jetbrains`配下のAPIと注釈を保持し、Releaseの配布物でKeyboardサービスが使えることを再確認した。縮小全体を止めず、動的に参照される境界へルールを限定する。[ComposeのProGuard設定](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html)

ビルドには依存JARの重複定義に関するProGuardのNoteが残る。ビルドと起動検査は成功しているが、正式製品の依存整理時には確認する。

## 配布物の自己診断

`--distribution-probe`で起動すると、実際のアプリ内で以下を実行し、JSON結果と終了コードを返す。

1. メインのネイティブウィンドウが表示状態になるまで待つ。
2. 共通スモーク（十進除算・115固定字形・限定BASIC等）を確認。
3. 同梱JBRのKeyboardサービスを確認。
4. サンプルBASICを入力待ちまで実行。
5. デバッグ窓を5回表示・非表示し、同じrun ID・入力要求が残ることを確認。
6. 2を入力し、処理終了と結果6.66666666667を確認して終了。

`verify_macos_distribution.py`はアプリを日本語・空白を含む別の一時フォルダへコピーし、JAVA_HOME等と外部JavaのPATH設定を外す。診断用user.homeも新しい一時フォルダへ置き、java.homeがアプリ内のruntimeと一致するかを検査する。これは同一Mac上の条件変更で、別のクリーンMacを使用した試験ではない。

`verify_macos_dmg.py`はDMGを検査して読取専用マウントし、中のアプリへ同じ検査を適用する。最後にマウントを解除する。診断で起動したアプリ以外のプロセスやGatekeeper設定を操作しない。

実画面の目視や実キーによる操作は、この自己診断の成功だけでは保証しない。

## 署名・公証と公開準備

現在はローカル評価用のad hoc署名。署名の整合性は保たれているが、Developer IDの信頼やApple公証とは異なり、Gatekeeper検査の終了コードは3（拒否）だった。今回、証明書作成、Appleアカウント変更、公証サービスへの提出、審査・公開は行っていない。

公開配布前にDeveloper ID署名・公証とダウンロードされた成果物での起動確認が残る。[Appleの配布用署名](https://developer.apple.com/documentation/xcode/creating-distribution-signed-code-for-the-mac)、[公証](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution)

## 再現

`prototypes/foundation`で、既存のJDK 21・Android SDK設定を用いて実行する（共通プロジェクトの構成時にSDK設定が必要だが、今回はAndroidターゲットの試験を実行していない）。

```sh
./gradlew :ui:jvmTest :ui:createDistributable :ui:createReleaseDistributable :ui:packageDmg :ui:packageReleaseDmg
python3 tools/verify_macos_distribution.py ui/build/compose/binaries/main/app/PBSessionProbe.app --output /tmp/pb-normal.json
python3 tools/verify_macos_distribution.py ui/build/compose/binaries/main-release/app/PBSessionProbe.app --output /tmp/pb-release.json
python3 tools/verify_macos_dmg.py ui/build/compose/binaries/main/dmg/PBSessionProbe-1.0.0.dmg --output /tmp/pb-normal-dmg.json
python3 tools/verify_macos_dmg.py ui/build/compose/binaries/main-release/dmg/PBSessionProbe-1.0.0.dmg --output /tmp/pb-release-dmg.json
```

[初回ビルドログ](../../prototypes/foundation/results/macos-distribution-build.log)、[保持ルール適用後のビルド・試験ログ](../../prototypes/foundation/results/macos-release-fixed-build.log)、[最終集計](../../prototypes/foundation/results/macos-distribution-summary.json)を保存した。

## 持ち越し

macOS 13・Intel Mac・別のクリーンMacでの検証、実キーボード／実コントローラ、Developer ID署名・公証は持ち越す。他4OSは方針変更後に進めていない。今回のLinux環境確認用に起動したDebian VMは終了し、稼働VMが0台であることを確認した。
