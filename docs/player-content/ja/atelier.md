# Atelierについて

Pokecom PB Atelierは、PCでPB-100系のBASICプログラムを作成・編集し、動きを調べるためのデスクトップアプリです。Playerと同じBASIC実行エンジンを使い、実行位置、変数、エラーをデバッガで確認できます。開発モードではファイルツリーから外部エディタを開いたり、WAVやシリアルで実機とプログラムをやり取りしたりできます。

## AtelierからPlayerへ

Atelierの「ファイル」→「PlayerへQRで送る…」でQRを表示し、Playerの「ソースファイル」→「QR読込…」で読み取ります。読み込みを確定すると、Atelierで確定済みの全バンクがPlayerに入ります。QR転送にインターネット接続は不要です。

## ファイルで受け渡す

両アプリは同じ`.bas`ファイル形式を使います。AtelierからPlayerへの受け渡しに加え、Playerで変更したソースをセーブしてAtelierで開き、デバッグや編集を続けることもできます。

## プロジェクト

Atelierの「ヘルプ」メニューからアプリ内ガイドとリポジトリを開けます。

[GitHubリポジトリ](https://github.com/digihori/pokecom-go-pb)
