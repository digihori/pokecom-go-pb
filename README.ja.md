# Pokecom GO PB

[English](README.md) · 日本語

**PBのプログラム工房**

**Pokecom GO PB** は、CASIO PB-100系のBASIC環境を再現するプロジェクトです。

- **Pokecon PB Atelier** は、BASICを作成・編集・実行するデスクトップアプリです。「ウィンドウ」メニューからデバッグウィンドウを開くと、ソース、実行位置、変数を確認できます。
- **Pokecon PB Player** は、PB-100風のキーとLCDを備えたAndroid・iOSアプリです。端末上でBASICを入力・実行し、全10バンクをセーブ・ロードできます。ヘルプは日本語と英語に対応しています。

両アプリはBASIC実行エンジンとUTF-8の `.bas` 形式を共用します。ファイルは双方向にやり取りでき、AtelierからPlayerへはQRコード1枚でも転送できます。

テクニカルプレビューではAndroid・iOS版PlayerとmacOS版Atelierを公開対象とし、Windows・Linux版Atelierの配布も予定しています。PB-100実機とのカセット転送用WAVの読み書きは開発中です。

- **[Atelier・Playerの使い方と対応範囲](docs/first-edition.md)**
- [Playerのプライバシーポリシー](docs/player-content/ja/privacy.md) / [Privacy Policy](docs/player-content/en/privacy.md)
- **[初回配布候補と検証範囲](docs/implementation-i6a.md)**
- **[2026年12月2日時点の開発引き継ぎ](docs/handoff-2026-12-02.md)**
- [KEY／KEY$と入力元別の押下状態](docs/implementation-i3d6.md)
- [VAL変換とSTR$](docs/implementation-i3d5.md)
- [PB文字順の文字列比較](docs/implementation-i3d4.md)
- [LEN・MID／MID$](docs/implementation-i3d3.md)
- [文字列INPUT](docs/implementation-i3d2.md)
- [文字変数・連結・表示](docs/implementation-i3d1.md)
- [実数指数のべき乗](docs/implementation-i3c6.md)

- [PI・RND・RAN#と乱数の再現](docs/implementation-i3c5.md)
- [角度モード・三角／逆三角関数と対応範囲](docs/implementation-i3c4.md)
- [平方根・対数・指数関数と対応範囲](docs/implementation-i3c3.md)
- [整数べき乗・基本関数・閉じ括弧省略](docs/implementation-i3c2.md)
- [数値方針・範囲・表示と未確定事項](docs/implementation-i3c1.md)
- [FOR／NEXTとループ状態・現在の対応範囲](docs/implementation-i3b.md)
- [数値比較・分岐・サブルーチンと現在の対応範囲](docs/implementation-i3a.md)
- [外部ソースの実行・デバッグと対応範囲](docs/implementation-i2.md)
- [最小枠組みの実装・起動方法](docs/implementation-i1.md)
- [現在の採用方式・初回範囲案・実装条件](docs/implementation-baseline.md)
- [要求仕様書](docs/requirements.md)
- [BASIC詳細仕様（pokecom2実装基準）](docs/basic-specification.md)
- [基本設計](docs/basic-design.md)
- [デスクトップの画面構成・外部エディタ・AI連携](docs/desktop-experience.md)
- [ソース表記・アプリ内表現・実機コードの分離案](docs/code-representation-proposal.md)
- [主要技術の選定](docs/technology-selection.md)
- [技術選定 第2段階（実行制御・保存・周辺連携）](docs/technology-selection-details.md)
- [バージョン構成・数値計算・iOS共通基盤の評価計画](docs/version-and-foundation-evaluation.md)
- [技術試作・初回評価結果](docs/foundation-evaluation-results.md)
- [除算の切り分け・補完候補の評価](docs/decimal-division-evaluation.md)
- [セッション制御・LCD・Compose接続の評価](docs/session-lcd-evaluation.md)
- [BASIC・Android・停止応答の検証続報](docs/language-platform-evaluation.md)
- [特殊記号・境界変換の検証](docs/symbol-boundary-evaluation.md)
- [技術検証：段取り1〜4の結果](docs/phase14-evaluation.md)
- [キー入力・コントローラの検証と残る実機確認](docs/key-input-evaluation.md)
- [macOS・通常／Release配布物の検証](docs/macos-distribution-evaluation.md)
- [システム設計・実装計画](docs/design-and-implementation-plan.md)
- [追加インプット記録](docs/input-notes.md)
- [特殊記号・エスケープ仕様](docs/references/escape-codes.md)
- [既存WAV変換スクリプトの調査](docs/references/pbsavea-review.md)
- [旧Pokecom GOの実装調査](docs/references/pokecom2-analysis.md)

![コンセプトイラスト](docs/images/pokecom-go-pb-concept-v2.png)

## 起動

macOSでは、プロジェクト直下の`run.command`をダブルクリックするか、ターミナルで実行します。

```sh
./run.command
```

JBR/JDK 21を自動検出し、最新のコードをビルドして起動します。初回ビルドにはネット接続が必要です。JAVA_HOMEがJDK 21を指していれば、その設定を使います。別の作業ディレクトリからも起動できます。

### Android版 Player

Android Studioでリポジトリを開き、SDK 36とGradle用のJDK 21を用意します。同期後に `player-android` を実行構成で選び、エミュレーターまたは端末を指定してRunを押します。ターミナルからAPKを作る場合は `./gradlew -PincludePlayer=true :player-android:assembleDebug` を実行します。

### iOS版 Player

`player-ios/PokecomPBPlayer.xcodeproj` をXcodeで開き、**Pokecom PB Player** スキームでiPhoneまたはiPadのSimulatorを選び、Runを押します。Kotlin/NativeのフレームワークはXcodeがビルドします。Gradle起動用のJDKをXcodeが検出できない場合は、`JAVA_HOME` を設定したターミナルから `xcodebuild` を起動してください。

Apple Silicon上のSimulator向けビルドをターミナルから実行する場合は、リポジトリ直下で次を実行します。

```sh
xcodebuild -project player-ios/PokecomPBPlayer.xcodeproj \
  -scheme 'Pokecom PB Player' -configuration Debug \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath player-ios/build/xcode CODE_SIGNING_ALLOWED=NO build
```

実機で起動する場合はXcodeの Signing & Capabilities でチームを選択します。横画面の右上メニューの「プログラム」から、UTF-8の `.bas` ファイルを保存・読み込みできます。読み込みが成功すると全バンクがファイルの内容に置き換わります。入力したプログラムとPB-100／FX-700Pのスキン設定はアプリ内に保存されます。

## 製品用ビルド

JBR/JDK 21をJAVA_HOMEへ設定し、リポジトリ直下で実行します。

```sh
./gradlew verify
./gradlew :desktop-app:run
```

技術試作のビルドは従来どおり`prototypes/foundation`で実行します。


## ライセンス

Pokecom GO PBは [MITライセンス](LICENSE) で提供します。第三者ライブラリには各ライブラリのライセンスが適用されます。Playerの主な依存ライブラリは [第三者ライセンス情報](docs/player-content/ja/licenses.md) を参照してください。

Playerの「ヘルプ」と「バージョン情報」の本文は [docs/player-content](docs/player-content) の日本語・英語ファイルを編集します。AndroidとiOSのビルドはこのディレクトリとルートのMITライセンスを取り込みます。
