# Pokecom GO PB

[English](README.md) · 日本語

Pokecom GO PB は、CASIO PB-100系のBASIC環境を再現するプロジェクトです。

## はじめに

1980年代、ポケットコンピューターが流行した頃は、カシオ派とシャープ派に分かれていました。カシオの PB-100 のプログラミング言語は BASIC で、マシン語の入力には対応していませんでした。BASIC の処理が速く、アクションゲームも作れるポケコンでした。

これまで、シャープ系とカシオ系をそれぞれ再現する Android アプリを Pokecom GO シリーズとして提供してきました。PB のプログラムを今の PC で開発しやすくしたいと考え、作成・実行・デバッグをひとつのデスクトップアプリで行える **Pokecom PB Atelier** を開発しました。モバイル用の **Pokecom PB Player** は、Android に加えて iPhone にも対応しました。Atelier で作ったプログラムを Player に転送すれば、外出先でも自作ゲームを動かして、思わずニヤニヤする。そんな楽しみ方もできます。

実機とは、カセットインターフェースを使って WAV で SAVE／LOAD できます。対応する USB シリアルインターフェースを使えば、カセット経由より高速にプログラムを転送できます。PC で書いたプログラムを実機で試したり、実機のプログラムを Atelier に取り込んで編集したりできます。

旧 Pokecom GO シリーズのサポートは終了し、今後は Pokecom PB Atelier と Pokecom PB Player をサポートします。

## Pokecom PB Atelier — 1.1.0

AtelierはPB BASICのプログラムを作成・実行・デバッグできるデスクトップアプリです。

- BASICの動作モードは「V1＋V2拡張」（既定）、「V1準拠」（PB-100）、「V2準拠」（PB-110）から選べます。
- `.bas` ファイルにバンク見出しがある場合は全バンクに、ない場合は選択中のバンクに読み込みます。カセットWAVとシリアル通信の操作は「ツール」メニューにあります。
- **コンパクトモード**ではポケコン本体を表示します。**開発モード**ではファイルツリーと、サイズを調整できる下部のデバッグパネルが使えます。
- ツリーからUTF-8の `.bas` を開き、システムのエディタで保存した変更をAtelierへ反映できます。QRコード表示、WAV変換、シリアル送信の準備もツリーから行えます。
- PBカセット用WAVを保存・読み込みできます。解析画面には波形、Rawデータ、BASIC、診断が表示されます。
- 対応するシリアル変換インターフェースを使って、実機とBASICを送受信できます。送信プレビューに、実機を `LOAD` と `LOAD A` のどちらで待機させるかが表示されます。
- 「Rawファイル送信」では、ファイル名、サイズ、先頭のバイト列を確認し、「送信」でファイル全体をそのまま送れます。

**[GitHub Releasesからダウンロード](https://github.com/digihori/pokecom-go-pb/releases)**

配布用ワークフローは、Apple Silicon Mac向けDMG（macOS 13以降）、Windows x64向けMSI、Linux amd64向けDEBを生成します。入手可能なファイルはリリースごとに確認してください。BASIC の動作や速度は実機と異なる場合があります。

アプリ内では **「ヘルプ → はじめに」**でこのページを開けます。**「ヘルプ → Atelier の使い方」**でオフラインガイドを読めます。

- [使い方](docs/first-edition.md)
- [ビルドとパッケージ作成](docs/develop/build.md)
- [BASICサンプル](examples/)

## Pokecom GO Converter

[ブラウザでConverterを開く](https://pokecom-go-converter.pages.dev/)

PCやスマホでPB-100／PB-110用のBASICをチェックし、`SAVE` または `SAVE A` 形式のWAVを作成できます。実機に向けてそのまま再生することも、WAVをダウンロードすることもできます。ソースはブラウザ内で処理され、サーバーには送信されません。初回起動後に「オフライン利用可」と表示されれば、ネット接続なしでも使えます。

## Pokecom PB Player

PlayerはAndroid・iPhoneでポケコン風のキーとLCDを使ってBASICを実行できるアプリです。Atelierと `.bas` ファイルをやり取りでき、AtelierからはQRコードでも転送できます。[Playerのヘルプ](docs/player-content/ja/player.md)と[プライバシーポリシー](docs/player-content/ja/privacy.md)も参照できます。

[開発資料](docs/develop/README.md) · [MITライセンス](LICENSE) · [Playerの第三者ライセンス](docs/player-content/ja/licenses.md)
