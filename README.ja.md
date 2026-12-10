# Pokecom GO PB

[English](README.md) · 日本語

Pokecom GO PB は、CASIO PB-100系のBASIC環境を再現するプロジェクトです。

## Pokecom PB Atelier — テクニカルプレビュー 0.1.0

AtelierはPB BASICのプログラムを作成・実行・デバッグできるデスクトップアプリです。ポケコン風のキーやPCキーボードで入力し、UTF-8の `.bas` ファイルを保存・読み込みできます。「ウィンドウ」メニューからデバッグ画面を開くと、実行位置や変数を確認できます。

**[GitHub Releasesからダウンロード](https://github.com/digihori/pokecom-go-pb/releases)**

配布対象はmacOS 13以降のApple Silicon Macです。DMGを開き、**Pokecom PB Atelier** を「アプリケーション」フォルダへコピーしてください。テクニカルプレビューではBASICの動作が実機と異なる場合があります。カセット転送用WAVの読み書きは開発中です。

- [使い方](docs/first-edition.md)
- [BASICサンプル](examples/)

## Pokecom PB Player

PlayerはAndroid・iPhoneでポケコン風のキーとLCDを使ってBASICを実行できるアプリです。Atelierと `.bas` ファイルをやり取りでき、AtelierからはQRコードでも転送できます。[Playerのヘルプ](docs/player-content/ja/player.md)と[プライバシーポリシー](docs/player-content/ja/privacy.md)も参照できます。

[開発資料](docs/develop/README.md) · [MITライセンス](LICENSE) · [Playerの第三者ライセンス](docs/player-content/ja/licenses.md)
