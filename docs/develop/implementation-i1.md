# I1：製品用の最小枠組み

実装日: 2026-11-29。製品実装へ着手し、最小モジュール・共通契約・セッション・macOS画面を実装した。技術試作は`prototypes/foundation`に残し、製品ビルドはリポジトリ直下へ分離した。

## 実施した順序

| 作業 | 実装内容 |
| --- | --- |
| 1 プロジェクト | pb-core／pb-session／desktop-app、Gradle wrapper 9.5.0とSHA-256、版カタログ、JDK 21 |
| 2 共通契約 | ソースID・版・原文範囲、命令位置、十進値の公開境界、論理文字・12セルLCD・診断 |
| 3 セッション | actor、操作ID・受理応答、状態版・run ID、入力要求ID、単一所有の実行状態 |
| 4 最小の実行経路 | 定数代入・数値入力待ち・表示・終了の命令列。BASICパーサーや演算はまだ実装しない |
| 5 画面 | 12セルLCD・実行操作・入力欄と、同じセッションを観察する独立した状態ウィンドウ |
| 6 確認 | 共通契約・セッション・画面接続の試験、通常／Releaseアプリの起動自己診断 |
| 7 記録 | 本書・設計・実装計画・再現用スクリプトへ反映 |

## 構成と起動

```text
pb-core       ソース、値、固定文字、実行用命令と最小実行機械
pb-session    操作列、継続状態、時計、状態通知
desktop-app   macOSのCompose画面・状態窓・内蔵サンプル
```

コードの依存方向はdesktop-app → pb-session → pb-core。coreにCompose・Java・ファイル・OS・数値ライブラリの依存はない。commonMainに共通処理を置き、今回のビルドターゲットはJVMのみ。Android SDKやiPhone実機を製品ビルドの前提にしていない。他OSターゲットの追加・動作保証は後続。

JBR/JDK 21をJAVA_HOMEへ設定して実行する。

```sh
./gradlew verify
./gradlew :desktop-app:run
./gradlew :desktop-app:createDistributable :desktop-app:createReleaseDistributable
python3 tools/check_legacy_assets.py
```

通常アプリは`desktop-app/build/compose/binaries/main/app/Pokecom PB Atelier.app`、Releaseアプリは`desktop-app/build/compose/binaries/main-release/app/Pokecom PB Atelier.app`。

配布設定の1.0.0はjpackageの制約に合わせた内部ビルド用メタデータ。プロジェクト版は0.1.0-SNAPSHOTで、初回公開版の番号・正式bundle IDを確定したものではない。最低OS宣言は13.0、実際の確認はmacOS 27.2.1 arm64。Developer ID署名・公証は今回実施していない。

## 操作できること

起動時に内蔵サンプルの命令列を読み込む。RUNでAへ1を設定し、Bの数値入力を待つ。EXEで入力を渡し、BをLCDへ表示して終了する。一時停止・再開・1命令、入力待ちでの停止、状態ウィンドウの表示・再表示に対応した。

内蔵サンプルはBASICに見える原文と、手で構築した実行用命令の組。原文を解析して実行しているわけではない。ファイルを開く機能や汎用BASICインタープリタが完成したという意味ではない。

状態ウィンドウは、ソース版、次の命令・直前の命令、入力要求、変数と値、表示待ちを同じセッションから表示する。閉じても実行状態は残り、メイン終了時にセッションを終了する。

## 共通契約の要点

- 原文範囲はソースID・版と対応付ける。実行側はロード時点のSourceDocumentを保持する。
- DecimalValueは十進文字列の構文を検査し、正確な文字列を保持する。丸め・計算範囲・数値表示を確定せず、算術ライブラリ型をUIへ出さない。
- 数値入力の1024文字上限はホスト側の資源上限で、実機の桁数・ステップ・行長ではない。DecimalValueの等値判定は保持テキストの一致であり、数値としての比較・算術は後続の数値処理へ分ける。
- LCDは通常文字と論理特殊記号の12セル。115の固定ドットパターンを旧版から取り込み、25記号の旧グリフ参照を検査した。Unicodeの数値を旧特殊グリフIDと同一視しない。
- CompiledProgramとスナップショットは可変な実行状態を外へ渡さない。取得済みの値・LCDを後の実行で書き換えない。
- 操作には一意のIDと明示的な応答がある。StateFlowの購読だけで操作の完了を判断しない。
- 期待run ID／状態版、入力要求IDが古い場合は拒否する。再RUNで前の入力が新しい実行へ適用されない。
- 入力待ちとデバッガ停止は別。停止中の入力供給は値を設定するが、再開するまで次命令を実行しない。
- 表示送りは命令実行と別の期限で動く。初期間隔300msは枠組みの設定で、実機のタイミング確定ではない。停止中も表示を送り切り、同じPRINT相当命令を再実行しない。
- 通常の操作で実行期限を毎回延ばさず、操作が続いても実行が進む構成とした。
- 終了・所有scopeのキャンセル時は、待機中・キュー内・送信待ちの操作を解決する。操作のawait取消は、投入済み操作の巻き戻しではない。
- 未定義変数等の診断は枠組みのエラーであり、PB実機の初期変数値やエラー番号を採用したものではない。

## 受入確認

製品用の契約試験と、内蔵サンプルを使うセッション接続試験を用意した。ソース版の不一致、十進文字列の保持、固定字形・13セル表示、入力待ち、命令単位実行、古い操作の拒否、再RUN、前面状態のAPI、操作継続時の実行、キャンセルと終了処理を対象にする。

配布物は`tools/verify_macos_foundation.py`で、別の日本語・空白パスへコピーし、外部Javaの設定を外して起動する。共通の実行結果、同梱runtime、状態窓5回の再表示と同じ入力要求の維持、通常／Releaseの署名整合を確認する。実キーボード・コントローラ・全PB仕様の検証ではない。

```sh
python3 tools/verify_macos_foundation.py 'desktop-app/build/compose/binaries/main/app/Pokecom PB Atelier.app' --output /tmp/pb-i1-normal.json
python3 tools/verify_macos_foundation.py 'desktop-app/build/compose/binaries/main-release/app/Pokecom PB Atelier.app' --output /tmp/pb-i1-release.json
```

最終確認はcore 5件・session 11件・desktop 1件、合計17件が成功（失敗・エラー・スキップ0）。通常／Releaseの両配布物で自己診断も成功した。[受入結果](../verification/i1-results.json)と[ビルドログ](../verification/i1-build.log)へ保存済み。技術試作側の試験数と合算しない。Releaseビルドには依存JARの重複定義に関するProGuardのNoteが残るが、ビルド・起動検査は成功している。

## I2へ引き継ぐこと

次はファイル読込・保存、ソース版管理、実際の解析から命令列を生成する経路を追加する。最初は代入・四則・PRINT／INPUTを縦に接続し、その同じ原文と命令位置を状態ウィンドウへ示す。

PBの演算・丸め・表示・エラー、完全な文法、FOR／GOSUB、ページ、容量計数、実機風の対話編集・ソフトキー・Physical入力、OSの前面／背面通知との結合は今回未実装。[不足台帳](compatibility-gap-register.md)と[I1〜I6の計画](design-and-implementation-plan.md)に従って拡充する。WAV・QR・MCP、Player、他OSの追加検証は進めていない。
