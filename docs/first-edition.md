# Atelier・Player 初版の確認手順

## PB-100の基本操作

- SHIFT は次のキーの上段刻印を入力する。MODE → . で EXT を切り替える。EXT 中は小文字を入力し、SHIFT で下段刻印を入力する。EXT＋SHIFT の数字キーでは 0 が RUN、1 が WRT。2〜9 は保留。入力できる間は LCD にカーソルが点滅する。カーソル位置の通常入力は上書きし、SHIFT → DEL（INS）で空白を挿入する。
- 起動時は RUN モードで `READY P0` を表示する。たとえば `7 * 8` を入力し、EXE で `56` を表示する。ANS で直前の答えを数式に使える。
- MODE → 1 で WRT に切り替えるとバンク0が点滅し、SHIFT → 数字でバンク0〜9を選べる。プログラムがあるバンクは番号が空白になり、選択中はアンダーバーが点滅する。行番号と文を入力し、EXE で確定すると入力カーソルが消える。同じ行番号で置き換える。行番号だけを入力して EXE を押すとその行を削除し、LCDを消去して左端の入力カーソルに戻る。プログラムはアプリを終了しても保存される。ファイルやサンプルを開くと、読み込んだ内容で現在の領域を置き換える。
- MODE → 0 は RUN モードへの切り替え。SHIFT → 数字で指定領域を実行する。`RUN` + EXE で現在の領域を実行し、`RUN 20` + EXE で指定行以降を実行する。
- `LIST` は RUN で順送りし、WRT では EXE で表示行の編集を確定して次の行に進み、最後の行の次はバンク一覧に戻る。FX-700Pのスキンでは上下キーでも移動できる。LIST表示前は、↓で最初の行、↑で最後の行を開く。WRT の `CLEAR` と `NEW` は選択中のバンクを消去し、`CLEAR A`、`NEW A`、`NEW ALL` は全バンクを消去する。全バンク消去のコマンドは空白なしでも入力できる。消去後はバンク一覧に戻る。STOP で一時停止し、EXE で続行する。
- 本体のRUN操作で実行中の `PRINT` は、LCDに結果とSTOPを表示して EXE を待つ。カーソルは表示しない。末尾がセミコロンの `PRINT` は自動で進む。プログラム末尾の `PRINT` を EXE で確定すると、LCDが消えて1桁目に入力カーソルが出る。

参照資料の第4章（手動計算）と第5章（プログラム操作）を基準にしている。 [CASIO PB-100 取扱説明書](https://www.themolecularuniverse.com/refs/Casio-PB-100-Instruction-Manual.pdf)

番号付きBASICの実行は現在の対応命令の範囲。領域間 GOTO／GOSUB、実機の容量制限と残ステップ表示、TRACE・プリンタ・テープ関連、電源断相当の変数保持は未対応。

## 共通サンプル

1. [first-edition.bas](../examples/first-edition.bas) を開いて RUN する。LCD に `READY` が短く表示された後、`INPUT A` 待ちになる。
2. `2` を入力して確定する。LCD に `4` と STOP が表示される。本体のRUN操作では EXE で続行し、END で実行が完了する。
3. もう一度 RUN し、INPUT 待ちで「実行終了」を押す。続けて RUN すると最初から実行できる。
4. [first-edition-invalid.bas](../examples/first-edition-invalid.bas) を開く。1 行目の不完全な式に対する構文診断が表示される。

## Atelier と VS Code

Atelierのメイン画面はPlayerと同じPB-100のソフトキー配置を使う。ウィンドウをリサイズしてもパネルの縦横比を維持する。マウスでもPCキーボードでも入力できる。PCでは F2 が MODE、F4 が SHIFT、Enter が EXE、Esc が STOP、矢印キーがカーソル移動、Backspace／Delete が DEL。F6 は ANS、F7 は指数キー、F8 は AC。たとえば F2 → 1 で WRT、F4 → 0 で P0 を選ぶ。ファイル操作は「ファイル」、入力欄は「実行」、実行状態は「ウィンドウ」、キー操作一覧は「ヘルプ」から開ける。

- `./gradlew :desktop-app:run` で Atelier を起動し、ファイルメニューから共通サンプルを開く。実行状態ウィンドウでは、読み込み時点のソースと実行位置を確認できる。
- `./gradlew :desktop-app:packageReleaseDmg` で macOS 用の開発用 DMG を生成する。生成物は [既存の DMG 検証手順](implementation-i6b.md) で確認できる。
- VS Code の開発用ウィンドウを `code --extensionDevelopmentPath="$(pwd)/vscode-extension" "$(pwd)/examples"` で開く。ユーザー設定の `pokecomPb.atelierExecutable` に、DMG からコピーしたアプリまたは `:desktop-app:createDistributable` で生成したアプリの `Contents/MacOS/Pokecom PB Atelier` の絶対パスを設定する。
- 保存済みソースを開き、コマンドパレットで「Pokecom PB: 保存済みソースを実行」を選ぶ。「Pokecom PB LCD」出力に固定字形の LCD と入力待ちが出る。「Pokecom PB: INPUTに応答」「Pokecom PB: 実行終了」で操作する。診断は「問題」にも出る。実行中にエディタで編集すると、現在のバッファに対する実行位置表示は消える。

## Atelierのプログラムファイル

「ファイル」メニューのLOAD／SAVEは全バンク用。この操作はPC上のファイルを対象にする。BASICの `SAVE`／`LOAD` 文によるカセットI/F操作は別途対応する。

保存先はUTF-8のテキスト（拡張子 `.bas`）。旧版と同じ `[P0]`〜`[P9]` の見出しの下に行番号付きのソースを置く。PB特殊記号は既存のエスケープ表現を使う。詳細は [旧版のテキスト形式](basic-specification.md#33-テキスト形式) と [エスケープ表](references/escape-codes.md)。

```text
[P0]
10 PRINT "HELLO"
[P1]
20 PRINT 2
```

- **LOAD**は10バンクすべてをファイルの内容に置き換える。見出しがないバンクや空の見出しのバンクは空になる。見出しなしのBASICソースはP0に読み込む。読み込みに失敗した場合は現在のバンクを保持する。
- LOADは空行と、行頭の空白を除いてシングルクォート・ダブルクォート・`#` で始まる行を読み飛ばす。行番号付きのプログラム行に含まれる記号はそのまま読み込む。
- **SAVE**は空のバンクを含む10個の見出しを出力し、WRTでEXEにより確定した行を保存する。

## Player

- Android SDK 36 と JDK 21 を利用できる状態で `./gradlew -PincludePlayer=true :player-android:assembleDebug` を実行する。デバッグ APK は `player-android/build/outputs/apk/debug/player-android-debug.apk` に出力される。端末にインストールし、内蔵サンプルまたは右上のメニューの「開く」で選んだ UTF-8 の BASIC ソースを実行する。本体スキンの数字キーと EXE で数値を入力でき、右上のメニューからテキスト入力欄も利用できる。スキンは画面中央で縦横比を維持し、LCD はスキンの左上に表示する。スキン上で MODE → 0 により RUN モードを選び、S → 数字で指定領域を実行できる。実行を終了する操作は右上のメニューにある。容量は PB-100 標準の 544 ステップに対する推定表示。
- Apple Silicon の Mac では `./gradlew -PcheckPlayerIos=true :pb-session:iosSimulatorArm64Test` で iOS シミュレーター上の共通セッションを検証する。iOS の作業範囲は実行基盤まで。
- 初期スキンは PB-100。Androidでは右上のメニュー、Atelierでは「表示」メニューから、上下キーのあるFX-700Pスキンに切り替えられる。FX-700Pの右端のFキーは、押すたびに通常の刻印とF用の刻印を切り替える。F用の刻印を表示した状態でEXTを有効にすると、SHIFTと下2段のキーで関数を入力できる。たとえば SHIFT → A は SIN。
