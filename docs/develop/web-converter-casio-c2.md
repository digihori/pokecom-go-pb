# Web Converter CASIO C2 逐次デコード v1

確定したJS一式、manifest、再現手順は[C3引き継ぎ](web-converter-casio-c3.md)を参照。以下は本工程の検証記録。

## 統合担当への引き継ぎ（integration.md）

```text
日付・担当・完了工程・次工程 = 2026-12-22 JST・CASIO・C2 Web向けPCM逐次復調とローカル試験完了・C3未着手
リポジトリ・ブランチ・基準SHA・成果SHA・未コミット差分 = digihori/pokecom-go-pb・main・df3e2d666ff691b413bdb169cc139fd7fc25baad・1b4c380d3aab38557a6088150fbf246679f987b0・エンジン差分なし（C3確定時）
契約版・エンジン版・対応機種と形式 = v0.1案参照、CASIO C2試作。PB-100/V1・PB-110/V2、SAVE・SAVE A。PUTは未対応として拒否
成果物とmanifestの場所・SHA-256 = web-converter/build/stream/（ローカル試験専用）。manifestと配布用ハッシュは未作成
ビルド環境・再現コマンド = macOS 27.2.1 arm64、Gradle 9.5.0、Kotlin 2.4.21、Node.js 26.5.1、Android Studio JBR 25、JVMツールチェーン21。手順は下記
試験入力・期待値・実測値・未実施項目 = 生成・破損・分割・再試行・中止・実録音を確認。実録音全19区間の位置とバイト数、本文が両機種設定でC1のJVM版と一致。下表参照
端末・ブラウザ・録音長・処理時間・ピークメモリ = Mac、Node.js vm、139.561秒と49.449秒、処理約3.2秒と約1.2秒。実ブラウザ・スマホ・120分・ピークメモリは未測定
既知の制約・契約変更案・他担当への依頼 = 同じPCMの再読が必要。共通Workerに再読可能な範囲読み込みとパス別進捗を依頼。共通契約は未変更
```

## 再現と隔離

リポジトリ直下で実行する。録音引数を外すと生成試験だけを実行できる。試験は録音を分割して読み、複製や復元本文を保存しない。

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew -PincludeWeb=true -PincludePlayer=false -PcasioStream=true :web-converter:streamDist
node web-converter/test-stream.mjs "$HOME/Downloads/fox-save.wav" "$HOME/Downloads/fox-savea.wav"
./gradlew -PincludeWeb=true -PincludePlayer=false :web-converter:localDist :pb-core:jvmTest :pb-session:jvmTest
node web-converter/test.cjs
```

専用フラグ時だけ [Stream.kt](../../web-converter/src/c2Main/kotlin/Stream.kt) を組み込み、localDistを無効化する。通常ビルドのbuild/localにCasioStreamが含まれないことを確認した。既存PbWav、構文チェック、convert、公開用Worker、Atelier、Playerは変更していない。一括版の64 MiB・800万フレーム制限は維持する。

## 共通Workerとの接続案

[stream.mjs](../../web-converter/src/c2Main/stream.mjs) の `decodeCasio(engine, format, read, options)` はWorker内部用の非同期関数。現時点で共通UIやpostMessageの実装は含まない。engineは既存Workerと同順でUMDを読み込んだ `self["org.digihori.pb:web-converter"]`。入力例は以下のとおり。

```js
const format = {sampleRate:48000, bits:16, encoding:"pcm", channels:1, blockAlign:2, totalFrames};
const read = async (first, count) => {
    const start = dataOffset + first * format.blockAlign;
    return new Uint8Array(await file.slice(start, start + count * format.blockAlign).arrayBuffer());
};
const result = await decodeCasio(engine, format, read, {
    model:"PB-100", channel:"auto", signal, progress, maxFrames:65536
});
```

- 共通側でRIFF見出し、チャンク長、パディング、単一data、実ファイル長を検証し、dataOffsetと総PCMフレーム数を渡す。入力は8〜192 kHz、1/2chインターリーブ、リトルエンディアン整数PCM 8/16/24/32 bitまたはfloat 32 bit。channelは0、1またはauto（先頭から成功順）。readは同一範囲で同じバイトを返す。
- 8 MiBとmaxFramesの小さい方で均等分割。メモリ予算に基づくmaxFramesの決定は共通側。1回のfeedを最大32,768フレームに抑え、AbortSignal指定時に制御を返す。実行中のread自体は完了後に中止を確認する。
- 1チャンネルにつき振幅範囲の測定、復調の2回、必要時は間隔中央値で再復調して最大3回読む。無音なら1回で終了する。これは既存の全録音基準の閾値と再試行を保つため。内部のfinishPassがnullを返す場合だけ先頭から再読する。progressのprocessedFramesはchannel・passごとに0から数え直すため、全体進捗への換算は要調整。
- 波形全体は保持しない。トーン用32,768バイトとエッジ状態を保持し、12ビットの先読みと直前のリードを残して窓を移動する。復元フレームは1回の復調あたり最大9,216件、診断は50件まで、超過数はomitted。位置は0始まりの元PCMフレーム、区間は[firstFrame, endFrame)。byteCountはヘッダー・終端込み。無名は空文字のまま。SAVEは見出しなし、SAVE Aは空を含む10バンク。構文判定を行わず[C1の340行](web-converter-casio-c1.md)も保持する。
- result / error / cancelledを返す。無効フレームはframeOffsetとblockIndexを付与する。位置を特定できない構造エラーでは位置を省略する。ファイルI/O例外の翻訳、jobId、Workerの強制終了は統合側の担当。

## 試験結果

[試験コード](../../web-converter/test-stream.mjs) は実録音の各区間を既存JVM解析値に、本文をC1のSHA-256に照合する。時間はNodeでの1回分、分割読み込み込み。PB-100は上限65,536、PB-110は7,919フレームで読み込んだ。

| 録音 | 区間 | 復元バイト | PB-100 | PB-110 |
|---|---:|---:|---:|---:|
| fox-save.wav | 17 | 818 | 3158 ms | 3278 ms |
| fox-savea.wav | 2 | 798 | 1194 ms | 1138 ms |

- 生成SAVE・複数行のブロック分割・連続SAVE AのP2/P9・V2のBEEP・旧方式の合成矩形波を確認。一括投入、均等、不規則分割で応答全体が一致。短いSAVEと破損試料では1フレームずつの投入も一致。
- 波形の途中破損、末尾切断、無音、左右選択と自動切替、PUT拒否、転送速度ずれによる3回目の復調、入力不足・位置不連続、中止と再実行を確認。整数PCM各幅とfloat32で同一の合成波形を確認。
- 64フレーム上限の前後と倍数±1で欠落・重複なし。8,000,001フレームの無音に短い信号を続け、先頭位置が無音分だけ移動し本文が一致した。実時間120分試験やメモリ実測は別途必要。
- 通常版Web回帰試験は合格。Gradleの既存JVM試験はUP-TO-DATE。共通RIFF読み込みの異常系、ブラウザ連携、実機LOAD、配布判定は今回の対象外。
