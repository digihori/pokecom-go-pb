# Pokecom GO Converter（PWA）

[公開版](https://pokecom-go-converter.pages.dev/) はスマホからも利用できます。

## ローカル起動

リポジトリのルートから次のコマンドを実行し、[ローカル画面](http://127.0.0.1:8765/)を開きます。Macでは `web-converter/run.command` のダブルクリックでも起動できます。

```sh
./web-converter/run.command
```

JDK 21 と Python 3 が必要です。初回はGradleが依存ライブラリを取得します。ポートを変更する例は `PORT=8766 ./web-converter/run.command`。終了はターミナルで Ctrl+C を押します。静的ファイルだけをループバックアドレスで配信します。

## 使い方

1. UTF-8 または Shift_JIS の BASIC を開くか、ソース欄に直接入力します。ファイルは64 KiB、エディタは65,536文字・4,096行までです。
2. PB-100（V1）かPB-110（V2）とメモリを選択します。ステップ数はプログラムのみで、ほかのバンクの既存データや変数拡張分は含みません。
3. SAVE は選択バンクだけをチェック・保存します。SAVE A は全バンクが対象です。ファイルを開いた際はバンク見出しを検出すると SAVE A が選ばれます。**実機の LOAD A は全バンクを上書きします。**
4. テープ名は半角英数字1〜8文字です。構文・容量チェックに通ると自動的にWAVが生成されます。実機で LOAD または LOAD A を開始してから再生するか、WAVを保存してください。出力は22,050 Hz、8 bit、モノラル正弦波です。

入力ソースはブラウザ内のWeb Workerで処理し、実行・送信しません。編集時に前の処理と音声を破棄し、変換が8秒を超えると停止します。

## オフラインで使う

- HTTPSまたは同じ端末の localhost / 127.0.0.1 で開き、画面下に「オフライン利用可」が出るまで待ちます。スマホから Mac の LAN アドレスを HTTP で開いた場合はオンライン専用です。
- iPhoneはSafariの共有メニュー、AndroidはChromeのメニューから「ホーム画面に追加」または「インストール」を選びます。アイコンからオンラインで一度起動し、「オフライン利用可」を確認後に機内モードで再起動して試せます。
- ソースと変換設定はこのブラウザのIndexedDBに下書きとして自動保存します。「端末に保存」で名前が同じでも別の記録を追加し、「保存一覧」から復元・削除できます。「クリア」で現在の下書きが空になります。「.bas 保存」は全バンクの入力内容をUTF-8で書き出します。
- 保存先はURLのオリジンとブラウザに依存します。LAN版からHTTPS版へ移るときや、ブラウザからホーム画面版へ移るときは、先に .bas でバックアップしてください。ブラウザのサイトデータを削除すると保存内容やオフラインキャッシュも消えます。
- 更新の準備ができると上部に通知が出ます。「下書きを保存して更新」で再生を止めて新しい版へ切り替えます。全タブを閉じたときにも待機中の更新が反映されます。

## 開発

```sh
./gradlew -PincludeWeb=true -PincludePlayer=false :web-converter:localDist
node web-converter/test.cjs
```

変更後は再ビルドしてブラウザを再読み込みします。配信ディレクトリは `web-converter/build/local` です。Web Workerを使うためHTTP経由で開いてください。テストはNode.jsで実際の配信用JSを読み込み、FA-3実機検証済みのSAVE Aとの一致、バンク選択、構文・容量エラーなどを確認します。

配信用ファイルが変わると、ビルド時に `sw.js` のキャッシュ名も自動更新されます。公開対象は `web-converter/build/local` の中身のみです。`_headers` はCloudflare Pages用です。

PlaywrightとChromeを使える環境では、`node web-converter/test-offline.cjs` で独立したテストサーバーを起動し、オフライン再起動・保存・音声再生・更新を検証できます。

## Cloudflare Pagesへの手動反映

本番プロジェクトは `pokecom-go-converter`（Direct Upload）です。リポジトリルートで上記ビルドと検証を行い、公開時のみ認証済みのWranglerで次を実行します。

```sh
wrangler pages deploy web-converter/build/local --project-name pokecom-go-converter --branch main
```
