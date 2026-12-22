# CASIO C3 共通Web引き継ぎ 0.1.0-c3

**ローカル結合試験用。** Mac上で120分の合成WAVを最後まで解析し、末尾に配置した実機SAVEの本文と位置を確認した。確定した実装コミットから再生成済み。公開判定は別途行う。実機で連続120分収録した試料とスマホでの動作は未確認。

## integration.md 報告

```text
日付・担当・完了工程・次工程 = 2026-12-22 JST・CASIO・C3 Mac試験とローカル受け渡し準備・共通Webでの結合、スマホ実測と実機判定待ち
リポジトリ・ブランチ・基準SHA・成果SHA・未コミット差分 = digihori/pokecom-go-pb・main・df3e2d666ff691b413bdb169cc139fd7fc25baad・1b4c380d3aab38557a6088150fbf246679f987b0・dirty=false（エンジンとビルド入力。資料更新は別コミット）
契約版・エンジン版・対応機種と形式 = API 0.1案・0.1.0-c3・PB-100/V1、PB-110/V2、SAVEとSAVE AのBASIC双方向。PUTは対象外
成果物とmanifestの場所・SHA-256 = web-converter/build/c3/casio-c3-d5d3f0fe73a7.zip 内 engine/casio/manifest.json。ハッシュは下表
ビルド環境・再現コマンド = macOS 27.2.1 arm64・JBR 25・Gradle 9.5.0・Kotlin 2.4.21・Node 26.5.1・Python 3.14.3・Playwright＋Chrome 159.0.8154.113。下記参照
試験入力・期待値・実測値・未実施項目 = 生成、実録音、120分2種、破損、分割、再実行、ZIP照合に合格。スマホ・オフライン再起動・画面ロック・実機LOADは未実施
端末・ブラウザ・録音長・処理時間・ピークメモリ = MacのChromeで120分を5.05〜5.49秒、レンダラーRSS合計の観測最大375.33 MiB。Nodeで29.51〜33.29秒、プロセス最大RSS 197.77 MiB
既知の制約・契約変更案・他担当への依頼 = 同一ファイル再読、パス別進捗、モジュールWorker、既存の検証文言を下記の通り扱う。共通契約自体は変更していない
```

| 対象 | SHA-256 |
|---|---|
| ZIP | `c096921cdfb213ced23deb91e5eb759a3f7bd5c85a0a2f6c0cb3efbd3362f191` |
| manifest.json | `d5d3f0fe73a7d00aca42804bede7b75a5371eb5c6ce9704091aba0b0a99ae6be` |

展開済みの場所は今回 `web-converter/build/c3/stage-NzqO6n/engine/casio/`。再生成時は `web-converter/build/c3/current.json` のdestとzipを参照。ビルド出力はGit対象外でclean時に消える。ZIPはmanifestと読込順の8モジュールのみ。WAV・個人BASIC・試験コード・共通画面・外部CDN依存は含まない。[確定版manifestの照合用コピー](web-converter-casio-c3-manifest.json)を資料に同梱した。sourceCommitはエンジンを実装したコミットで、後続の資料コミットを指さない。実装とビルド入力に未コミット差分がないことを検査した。

コミット時刻とファイル権限を揃え、同一ビルド出力から2回作成したZIPのSHA-256が一致した。再コンパイル時はKotlin標準ライブラリのメタデータの順序が変わる場合がある。統合時は今回のZIPを優先し、再ビルドでハッシュが変わった場合は再検証して採用版を記録する。

## 接続手順

ZIPのengine/casioをそのまま同一オリジンに置く。manifestのapi、vendor、version、filesの各path・sha256を検査し、.mjsをJavaScriptのMIME型で配信する。Workerはモジュール形式で依存を自動読込する。全9ファイルをオフラインキャッシュ対象にする。既存公開版のworker.jsと置換しない。

```js
const worker = new Worker("./engine/casio/worker.mjs", {type:"module"});
const base = {api:"0.1",vendor:"casio"};
// manifestは照合済みのJSON、fileはユーザー選択のFile
worker.onmessage = ({data}) => {
    if (data.jobId === "v1" && data.event === "result" &&
        data.api === manifest.api && data.vendor === manifest.vendor &&
        data.sourceCommit === manifest.sourceCommit && data.version === manifest.version) {
        worker.postMessage({...base,jobId:"d1",op:"decode",model:"PB-100",channel:"auto",file});
    }
};
worker.postMessage({...base,jobId:"v1",op:"getVersion"});
// 中止時は同じjobIdで送る
// worker.postMessage({...base,jobId:"d1",op:"cancel"});
```

- Workerごとに同時1件、jobIdは再利用しない。progressの後にresult/error/cancelledを返す。別IDの並行要求はBUSY。cancelは進行中の同一IDに限る。旧IDの応答は破棄する。バージョン不一致時は開始しない。
- capabilitiesは機種・形式・方向・PCM条件を返す。validate/encodeはmodel、format、text、name、任意のbank（0〜9）、expanded（真偽）を渡す。例は `{model:"PB-110",format:"SAVE",text:"10 END",name:"TEST"}`。既存convertを使用するためvalidateも内部でWAVを生成し、応答からは除外する。encodeのbytesは転送済みArrayBuffer。構文・容量診断は現状VALIDATION_ERRORのparams.detailが旧文言で、日英の詳細コード化は残課題。
- analyze/decodeはFile、model、channel（auto、0、1）、任意のformatを渡す。analyzeは候補とメタデータを返し、decodeはtextも返す。無名は空文字、SAVEは元バンクを推測せず、SAVE Aは空を含む10見出し。復元後の再作成時は名前を指定し、[340行の既知の相違](web-converter-casio-c1.md)を自動補正しない。
- 付属Fileアダプタは単一dataのRIFF/WAVEを処理。奇数長チャンク、blockAlign、実長を検査する。RF64、複数data、WAVE_FORMAT_EXTENSIBLE、RIFF長が実長より4バイト大きい旧形式は対象外。共通側でRIFF走査を統一する場合は[C2のPCM読み込み境界](web-converter-casio-c2.md)を利用できる。
- 1chにつき全体の振幅測定、復調、必要時に速度補正を行う。progressのchannelとpassが変わるたびにprocessedFramesはリセットされる。作成用8秒タイムアウトを解析に適用しない。区間位置は先頭を含み終了を含まない元フレーム番号。上限は1回の復調で9,216カセットフレーム、診断50件。長い録音からの複数テープ抽出や大容量プログラムの保証はない。

## 120分の測定

録音は合成。48 kHz・16 bit・ステレオ、345,600,000フレーム、1,382,400,044バイト。右は無音、左の末尾139.561秒が実録音fox-save.wav。前半を無音とした試料と、振幅9000の2,400 Hz正弦波を入れ録音直前の1秒だけ無音にした試料を用意。対照は同条件の3分版。PB-100、autoで左を復元。確定SHAの各試料1回、ローカルファイル読み込み込み、音源生成とWorker起動は除外した。一部の測定は他の試験と並行しており、速度は参考値。

| 環境・前半 | 長さ | 処理秒 | 開始RSS MiB | 最大RSS MiB |
|---|---:|---:|---:|---:|
| Chrome・無音 | 3分 | 0.145 | 284.27 | 361.95 |
| Chrome・無音 | 120分 | 5.491 | 362.08 | 375.19 |
| Chrome・連続信号 | 120分 | 5.054 | 284.83 | 375.33 |
| Node・無音 | 3分 | 0.725 | 52.41 | 128.92 |
| Node・無音 | 120分 | 29.510 | 52.59 | 196.50 |
| Node・連続信号 | 120分 | 33.291 | 52.45 | 197.77 |

[測定値CSV](web-converter-casio-c3.csv)。Chromeはヘッドレス専用インスタンスのレンダラー3プロセスのRSS合計を約100 ms間隔と前後に観測。無音版は3分→120分の順で同一Worker、連続信号は別の起動。CSVは途中の20測定ごとの抜粋。共有ページの重複、短いピークの見逃しがあり得る。Worker単体のヒープ量やブラウザ全体のメモリではない。Nodeは各試料を別プロセスで実行し、process.resourceUsage().maxRSSと各パス10%ごとのRSSを記録。CSVの終了値は別時点のRSSで丸めと測定時差がある。

無音120分のNodeで1パス目の10%時点は125.52 MiB、同末尾193.02 MiB、2パス目末尾194.77 MiB。連続信号は2パス目の20%以降に約194〜197 MiBで推移した。全長に比例する継続的な増加は観測していないが、端末共通の安全上限は決められない。入力は最大65,536フレーム（今回256 KiB）ずつ、feedは最大32,768フレーム。ピークRSSにはランタイムやFile読み込みのバッファも含まれる。

全試料で17区間・818バイトとC1の本文SHA-256が一致。120分の第1区間開始は339,301,084、最終区間終了は345,451,472。原録音2本は両機種で全区間の位置と本文を別途照合した。ChromeでAPI版拒否、途中中止からの再実行、両機種のSAVEとSAVE Aの作成→解析→復元→再作成を確認。Nodeで再作成WAVのバイト一致、奇数長補助チャンク、複数data、巨大な宣言長、切断、整列異常、分割一致、破損、PUT、合成旧矩形波、既存配信用JSの回帰も確認した。

## 再現手順

次の実装SHAをチェックアウトした作業コピーの直下で実行。実機録音はローカルに限る。音源生成に約2.8 GB必要。Chrome試験にはPlaywrightをNodeから参照できる環境とChrome、psが必要。

```sh
export CASIO_SOURCE_SHA=1b4c380d3aab38557a6088150fbf246679f987b0
test "$(git rev-parse HEAD)" = "$CASIO_SOURCE_SHA" || exit 1
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -PincludeWeb=true -PincludePlayer=false -PcasioStream=true :web-converter:streamDist
node web-converter/c3/package.mjs
node web-converter/c3/test-package.mjs ~/Downloads/fox-save.wav ~/Downloads/fox-savea.wav
node web-converter/test-stream.mjs ~/Downloads/fox-save.wav ~/Downloads/fox-savea.wav
./gradlew -PincludeWeb=true -PincludePlayer=false :web-converter:localDist
node web-converter/test.cjs
D=$(mktemp -d)
python3 web-converter/c3/fixture.py ~/Downloads/fox-save.wav "$D"
python3 web-converter/c3/fixture.py ~/Downloads/fox-save.wav "$D" --pilot
for f in 3 120 pilot; do node web-converter/c3/bench.mjs "$D/$f.wav"; done
node web-converter/c3/browser.cjs "$D/3.wav" "$D/120.wav"
node web-converter/c3/browser.cjs "$D/pilot.wav"
```

基準録音がない場合はtest-package.mjs、test-stream.mjs、browser.cjsを引数なしで実行できる。長時間試験と録音依存の照合は省略される。実機録音と生成試料は共通Webに配布しない。モバイル実測、画面ロック・復帰、共通PWAでのオフライン初回実行は統合試験に残す。
