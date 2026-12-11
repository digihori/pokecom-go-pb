# Pokecom GO PB

[English](README.md) · 日本語

Pokecom GO PB は、CASIO PB-100系のBASIC環境を再現するプロジェクトです。

## Pokecom PB Atelier — テクニカルプレビュー 0.1.1

AtelierはPB BASICのプログラムを作成・実行・デバッグできるデスクトップアプリです。

- **コンパクトモード**ではポケコン本体を表示します。**開発モード**ではファイルツリーと、サイズを調整できる下部のデバッグパネルが使えます。
- ツリーからUTF-8の `.bas` を開き、システムのエディタで保存した変更をAtelierへ反映できます。QRコード表示、WAV変換、シリアル送信の準備もツリーから行えます。
- PBカセット用WAVを保存・読み込みできます。解析画面には波形、Rawデータ、BASIC、診断が表示されます。
- 対応するシリアル変換インターフェースを使って、実機とBASICを送受信できます。送信プレビューに、実機を `LOAD` と `LOAD A` のどちらで待機させるかが表示されます。

**[GitHub Releasesからダウンロード](https://github.com/digihori/pokecom-go-pb/releases)**

配布用ワークフローは、Apple Silicon Mac向けDMG（macOS 13以降）、Windows x64向けMSI、Linux amd64向けDEBを生成します。入手可能なファイルはリリースごとに確認してください。テクニカルプレビューではBASICの動作が実機と異なる場合があります。

アプリ内では **「ヘルプ → Atelier の使い方」**でオフラインガイドを読めます。**「ヘルプ → GitHub リポジトリを開く」**でプロジェクトをブラウザに表示できます。

- [使い方](docs/first-edition.md)
- [ビルドとパッケージ作成](docs/develop/build.md)
- [BASICサンプル](examples/)

## Pokecom PB Player

PlayerはAndroid・iPhoneでポケコン風のキーとLCDを使ってBASICを実行できるアプリです。Atelierと `.bas` ファイルをやり取りでき、AtelierからはQRコードでも転送できます。[Playerのヘルプ](docs/player-content/ja/player.md)と[プライバシーポリシー](docs/player-content/ja/privacy.md)も参照できます。

[開発資料](docs/develop/README.md) · [MITライセンス](LICENSE) · [Playerの第三者ライセンス](docs/player-content/ja/licenses.md)
