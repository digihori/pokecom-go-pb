# Atelier・Player 初版の確認手順

## PB-100の基本操作

- SHIFT は次のキーの上段刻印を入力する。MODE → . で EXT を切り替える。EXT 中は小文字を入力し、SHIFT で下段刻印を入力する。EXT＋SHIFT の数字キーでは 0 が RUN、1 が WRT。MODE → 2／3 はトレースの開始／解除、MODE → 4／5／6 は DEG／RAD／GRA。入力待ちではLCDのカーソルが点滅する。カーソル位置の通常入力は上書きし、DELでその位置の文字を削除する。SHIFT → DEL（INS）は空白を挿入する。文字入力、DEL、矢印などは長押しで繰り返せる。
- 起動時は RUN モードで `READY P0` を表示する。たとえば `7 * 8` を入力し、EXE で `56` を表示する。ANS で直前の答えを数式に使える。
- MODE → 1 で WRT に切り替えるとバンク0が点滅し、SHIFT → 数字でバンク0〜9を選べる。プログラムがあるバンクは番号が空白になり、選択中はアンダーバーが点滅する。行番号と文を入力し、EXE で確定すると入力カーソルが消える。同じ行番号で置き換える。行番号だけを入力して EXE を押すとその行を削除し、LCDを消去して左端の入力カーソルに戻る。プログラムはアプリを終了しても保存される。手入力では1行62文字が上限。長いプログラム行は、上限に収まるように引用符の外の空白を詰める。
- MODE → 0 は RUN モードへの切り替え。SHIFT → 数字で指定領域を実行する。`RUN` + EXE で現在の領域を実行し、`RUN 20` + EXE で指定行以降を実行する。
- `LIST` は RUN で順送りし、WRT では EXE で表示行の編集を確定して次の行に進み、最後の行の次はバンク一覧に戻る。FX-700Pのスキンでは上下キーでも移動できる。LIST表示前は、↓で最初の行、↑で最後の行を開く。WRT の `CLEAR` と `NEW` は選択中のバンクを消去し、`CLEAR A`、`NEW A`、`NEW ALL` は全バンクを消去する。全バンク消去のコマンドは空白なしでも入力できる。消去後はバンク一覧に戻る。STOPキーまたは `STOP` 命令で一時停止し、EXEで続行する。停止中にMODE → 0／1を押すとプログラムを終了し、RUNの `READY Pn`／WRTのバンク一覧へ移る。
- 本体のRUN操作で実行中の `PRINT` は、LCDに結果とSTOPを表示して EXE を待つ。カーソルは表示しない。末尾がセミコロンの `PRINT` は自動で進む。同じ `PRINT` 内で `CSR` を続けると、先に書いた位置の表示を更新してから次の位置を計算する。プログラム末尾の `PRINT` を EXE で確定すると、LCDが消えて1桁目に入力カーソルが出る。

参照資料の第4章（手動計算）と第5章（プログラム操作）を基準にしている。 [CASIO PB-100 取扱説明書](https://www.themolecularuniverse.com/refs/Casio-PB-100-Instruction-Manual.pdf)

`GOTO #式`、`GOSUB #式` で別バンクに移れる。WRTではLCD上部に残ステップ数を表示する。メニューで標準544ステップと拡張1568ステップを切り替えられる。プリンタ、カセットI/F、電源断をまたぐ変数保持は今後の対応範囲。

## 実行速度

Atelierの「設定」画面と、Playerの右上メニューでPB-100相当の80・90・100・110・120%を選べる。既定は100%で、選んだ速度は次回起動時にも適用される。BASIC命令や式の演算ごとに待ち時間を見積もる方式で、実機のCPUサイクルを個別に再現する精度は持たない。100%では `SIN`・`TAN`・`COS` それぞれに50 msを見込み、`COS TAN SIN 0*D` では三角関数分の150 msに命令と乗算の時間が加わる。

## 共通サンプル

1. [first-edition.bas](../examples/first-edition.bas) を開いて RUN する。LCD に `READY` が短く表示された後、`INPUT A` 待ちになる。
2. `2` を入力して確定する。LCD に `4` と STOP が表示される。本体のRUN操作では EXE で続行し、END で実行が完了する。
3. もう一度 RUN し、INPUT 待ちで STOP → MODE → 0 を押す。続けて RUN すると最初から実行できる。
4. [first-edition-invalid.bas](../examples/first-edition-invalid.bas) を開く。1 行目の不完全な式に対する構文診断が表示される。

## Atelier と VS Code

Atelierのメイン画面はPlayerと同じPB-100のソフトキー配置を使う。ウィンドウをリサイズしてもパネルの縦横比を維持する。マウスでもPCキーボードでも入力できる。PCでは F2 が MODE、F4 が SHIFT、Enter が EXE、Esc が STOP、矢印キーがカーソル移動、Delete が DEL、Backspace はカーソル左の文字を削除する。F6 は ANS、F7 は指数キー、F8 は AC。たとえば F2 → 1 で WRT、F4 → 0 で P0 を選ぶ。ファイル操作は「ファイル」から行う。「ウィンドウ」→「デバッグウィンドウ」でデバッグ情報の表示を切り替えられる。キー操作のガイドはメイン画面の下端に表示される。

- `./gradlew :desktop-app:run` で Atelier を起動し、ファイルメニューのLOADから `examples/first-edition.bas` を開く。実行状態ウィンドウでは、読み込み時点のソースと実行位置を確認できる。
- `./gradlew :desktop-app:packageReleaseDmg` で macOS 用の開発用 DMG を生成する。生成物は [既存の DMG 検証手順](implementation-i6b.md) で確認できる。
- VS Code の開発用ウィンドウを `code --extensionDevelopmentPath="$(pwd)/vscode-extension" "$(pwd)/examples"` で開く。ユーザー設定の `pokecomPb.atelierExecutable` に、DMG からコピーしたアプリまたは `:desktop-app:createDistributable` で生成したアプリの `Contents/MacOS/Pokecom PB Atelier` の絶対パスを設定する。
- 保存済みソースを開き、コマンドパレットで「Pokecom PB: 保存済みソースを実行」を選ぶ。「Pokecom PB LCD」出力に固定字形の LCD と入力待ちが出る。「Pokecom PB: INPUTに応答」「Pokecom PB: 実行終了」で操作する。診断は「問題」にも出る。実行中にエディタで編集すると、現在のバッファに対する実行位置表示は消える。

macOSでは先頭のアプリメニューから「Pokecom PB Atelierについて」と「設定…」を開ける。設定画面には実行速度、スキン、メモリをまとめている。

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
- LOADは空行と、行頭の空白を除いてシングルクォート・ダブルクォート・`#` で始まる行を読み飛ばす。行番号付きの行が62文字を超える場合は、引用符外の空白を詰める。文字列内の空白とエスケープ表記は保持する。
- **SAVE**は空のバンクを含む10個の見出しを出力し、WRTでEXEにより確定した行を保存する。

## QRでPlayerへ転送

1. Atelierの「ファイル」から「PlayerへQRで送る…」を選ぶ。全バンクの確定済みソースを圧縮してQRコード1枚にする。
2. AndroidまたはiOSのPlayerで右上のメニューから「プログラム」→「QR読込…」を選び、Atelierに表示されたコードを撮影する。
3. 読み込みを確定すると、Playerの全バンクがQRの内容に置き換わる。

圧縮後も1枚の上限を超える場合は、AtelierのSAVEで作ったファイルを使う。

## Player

- [Android StudioとXcodeでの起動手順](../README.ja.md#起動)。右上の「プログラム」にセーブ・ロード・QR読込がある。セーブは全10バンクをUTF-8の `.bas` ファイルに書き出す。ロードとQR読込は全バンクを置き換える。バンク見出しがないファイルはP0に読み込む。
- 両OSとも横画面でパネルの縦横比を維持し、カメラや画面の切り欠きを避ける。Apple Siliconでは `./gradlew -PcheckPlayerIos=true :pb-session:iosSimulatorArm64Test` でiOSシミュレーター上の共通セッションを検証できる。
- 初期スキンはPB-100。Playerの右上メニューとAtelierの「設定」画面から、上下キーのあるFX-700Pスキンに切り替えられる。FX-700PのFキーでF用の刻印を切り替え、EXTでSHIFTと下2段のキーを組み合わせると刻印の関数を入力できる。たとえば SHIFT → A は SIN。
- 「設定」からCPU速度・スキン・メモリを変更できる。右上メニューの「ヘルプ」では「Playerとは」「Atelierについて」を読める。「バージョン情報」にはアプリのバージョン、MITおよび第三者ライセンス、[プライバシーポリシー](player-content/ja/privacy.md)を掲載する。Playerのメニューと案内は、端末の言語に合わせて日本語または英語で表示する。
