# I6-a：初回配布候補と検証範囲

2026-12-02。Atelierの初回公開準備に着手した。ここで扱う配布候補はmacOS arm64の開発用縮小版。正式な公開対象と配布日は未確定。

| 対象 | 確認できた範囲 | 公開前の確認 |
| --- | --- | --- |
| macOS／CPU | Apple Siliconでソース実行、同梱JBR、移動先からの起動。パッケージの最低OS設定は13.0 | macOS 13実機、Intel向けビルドと起動 |
| BASIC | 代入・四則・比較・IF・GOTO・GOSUB／RETURN・FOR／NEXT、数値／文字列INPUT、PRINT、主要数値・文字列関数、通常面KEY／KEY$の実装範囲を回帰検査 | 実機と一致する数値境界や省略形、ページ・DEFM・追加変数、制御キーのKEY$ |
| ファイルと設定 | UTF-8と明示指定のWindows-31J、混在改行、BOM保持、外部編集・再読込の保護、命令間隔の復元 | 他の旧文字コード、バイナリ取込 |
| 入力 | macOSの画面でLogical／Physical、ソフトキー、入力確定・編集、キー解放の代表操作を確認 | 複数配列の実キーボード、実キーのF3同時押し、実コントローラ、実機キー刻印・返却値 |
| 容量 | 推定1,610ステップのBASICをAtelierで実行・再読込。544／1,568を画面に表示 | 実機残量、追加変数・複数ページを含む推定、実機やPlayerへの転送判定 |
| 署名・配布 | 開発用のアドホック署名で整合性を検査 | 開発者署名、公証、配布対象環境での初回起動 |
| その他OS | 共通コードの技術試作は別途記録 | Windows／Linux／Android／iOSの現行製品検証。iPhone実機は保留 |

詳細な実装範囲は[段階計画](design-and-implementation-plan.md)、機種や数値の未確認事項は[不足台帳](compatibility-gap-register.md)を参照する。PB-100系の実機互換性は項目ごとの照合対象。

## 開発用DMGの再現

JBR 21を `JAVA_HOME` に設定したmacOSで実行する。

```sh
./gradlew verify :desktop-app:packageReleaseDmg
```

成果物は `desktop-app/build/compose/binaries/main-release/dmg/`。DMGの整合性を検査し、読み取り専用でマウントする。収録アプリの自己検査では、日本語と空白を含む隔離先へアプリをコピーし、同梱JBRで起動する。Windows-31J、外部変更保護、実行速度復元、容量を超えるソースを含む受入検査を行う。公開用への昇格時は、署名と公証の記録を追加する。

回帰試験236件に成功した。macOS 27.2.1（26B131）arm64でDMGの整合性と読み取り専用マウント、収録アプリのソース・基盤自己検査、同梱JBR、開発用署名の整合性を確認した。DMGのサイズとSHA-256は[結果JSON](../verification/i6a-results.json)に保存した。

繰り返し検証には[I6-bのDMG検証コマンド](implementation-i6b.md)を使う。
