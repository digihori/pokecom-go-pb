# キー入力・コントローラの技術検証（段取り5）

更新日: 2026-11-29。共通入力の試作・自動試験を実施。段取り5は一旦完了として次段階へ進む。実キーボードでの配列切替・実コントローラ操作・環境別ライブ入力は未確認のまま持ち越す。

## 結果

| 対象 | 実施結果 | 確認していないこと |
| --- | --- | --- |
| 共通入力・BASIC／セッション等の回帰 | JVM38件、iOS Simulator向け38件が成功 | Androidでの再実行、PB実機との完全一致 |
| PC入力アダプター | JVM2件が成功。入力元ウィンドウの限定、Logical文字とPhysical位置の分離、修飾ショートカット時の解放 | 実イベントでのPhysical位置検証、異なる配列・実キーボード |
| JBRキーボードAPI | JBR 21.0.11で公開Keyboardサービスが利用可能と確認 | Windows／Linuxや通常のOpenJDKでの同等動作 |
| UI | JVM／iOSのコンパイル、macOS試作パッケージ作成・起動に成功 | 画面確認用ツールが起動せず、クリック・実キー操作の確認は未完了 |
| Apple GameController | macOSで公式APIをコンパイル・実行。仮想スナップショット5件を共通入力へ再生 | 検証時の接続台数は0。実コントローラ操作・接続／切断・無線遅延 |
| iOS GameController API | 同じSwiftコードをSimulator向けに型検査 | iOSでの実行・Player接続・実コントローラ |

合計78件、失敗・エラー・スキップ0。新規入力試験は共通9件（キー8＋Nativeスナップショット1）を両環境、PCアダプター2件。残りは影響のある言語・セッション・特殊記号の選択回帰試験。数学関数など、無関係な既存試験を今回すべて再実行したという意味ではない。

## 入力の分離

入力元から次の経路へ変換する。

1. キーの押下・解放：入力元ごとのownerと、PBキーの論理ID。KEYが参照する保持状態。
2. 確定文字：Logical入力の文字列。PBキー押下による文字挿入と重複させない。
3. 操作：EXE／STOP／削除／カーソル等。PBモード状態と、BASIC実行状態を区別。

ソフトキー、PC、ゲームパッドは最終的に同じ共通入力へ入る。セッションに接続した入力はactorが管理し、OSコールバックがBASIC変数や押下集合を直接変更しない。

同じPBキーをPCとゲームパッドが押す場合、一方の解放で他方の保持を消さない。解放時は押した時のownerを使い、その時点のSHIFTや文字配列で再変換しない。フォーカス消失・入力方式変更・切断・終了で保持を解放する。

試作のリピートはDELとカーソルに限定し、SHIFT／EXE／STOP等を長押しで再発火しない。Logical側の文字リピートはOSの確定文字経路に従う。最終の長押し速度やリピート対象は未決。

## 旧版のキー面・モード

固定コミットのKeyboard.javaの53キーについて、通常／SHIFT／EXT／EXT＋SHIFT／関数の5面を生成した。ラベルはCommon.java、押下優先順はMainActivity.javaのmBtnResIdsから取り込む。旧コードの数値は取込メタデータで、アプリのキーIDや実機WAVコードへ流用しない。

旧版由来の例：SHIFT＋LはPRINT、関数＋AはSIN、EXT＋Aはa、EXT＋SHIFT＋Aは\CI、SHIFT＋DOTは^、SHIFT＋数字はページ選択。MODE＋0/1はRUN/PRO、MODE＋4/5/6はDEG/RAD/GRAD、MODE＋DOTはEXT切替として入力状態を試した。

これらのモード・ページ・角度は今回の入力状態表示まで。限定BASIC実行系にPRO編集やページ切替・角度モードを実装したものではない。未定義MODE組合せは試作では無視する。実機の正式動作と、旧版のF・上下カーソル等の拡張を分けて確認する必要がある。

ソフトキー画面は通常ラベルとSHIFT面の参照を表示する検証用であり、実機筐体・副刻印の最終レイアウトではない。旧XMLにはFANCTION表記やカスタム用キーもあり、画像の刻印を含む実機との全件照合は未完了。

## Logical／Physical

- **Logical**：OSが確定した文字を入力する。押下状態は対応するPBキーへ結び付けるが、文字はKEY_TYPEDから1回だけ挿入する。PBのSHIFT面で同じ文字を再変換しない。
- **Physical**：標準QWERTY位置に対応するPBキーを押す。PBのSHIFT／EXT／関数面による変換を行い、KEY_TYPEDの文字は挿入しない。

JVMの通常KeyEventの文字／仮想キーコードを無条件に物理位置と見なさない。今回の接続はJBRの公開`Keyboard.getKeyEventUSKeyCode`を利用し、サービス／イベントが未対応の場合に推測で代用しない。新規に明示した依存は`org.jetbrains.runtime:jbr-api:1.9.0`。API実装はJBR側にあり、通常JDKで同じ機能が使えるとは限らない。資料は取得済み同バージョンのソースJARと[JetBrainsRuntime](https://github.com/JetBrains/JetBrainsRuntime)。

PC入力は検証ウィンドウのイベントだけを処理する。Cmd/Ctrl/Altショートカットは取り込まず、保持中のPCキーを解放する。他のアプリや本体の入力欄へグローバルなフックを置かない。F1/F2/F3は試作用のSHIFT/MODE/F割当で、正式なショートカットではない。

日本語IMEの未確定文字やPB未対応Unicodeは今回の入力対象外。共通の確定文字APIは未対応文字を含む入力を部分的に挿入しないが、IMEの実経路を確認したものではない。

## KEYとBASICへの接続

数値KEYの限定構文を試作へ追加した。押下状態は通常面で読み取り、SHIFT等で表示がPRINTへ変わっても元キーLの読み取りを保つ。複数押下は旧版の順序を使い、モード専用キーは比較候補から除外する。実機の同時押し優先順位を確定したものではない。

数値は今回、旧版由来の値（例：4はASCII 52、Lは76）で接続した。PB実機が返す数値コードとして確定しない。文字列KEY、修飾キー単独・同時押し時の実機仕様は要照合。

入力待ち中に数字→EXEで数値INPUTを完了し、押下中のキーをBASICのKEYで読み、STOPで一時停止できることをactor経由で検査した。STOPキーの強制終了／実機の再開条件まで採用したものではない。キー入力画面のTyped欄は256文字までの診断バッファで、実機の行長・論理セル編集・挿入削除・ANS等を備えた完成版エディタではない。

## ゲームコントローラ

共通側では標準化したボタン名とLX/LYを受ける。試作用割当は左4・右6・上8・下2、南ボタンEXE・東ボタンSTOP。正式な標準割当ではなく、差替可能なマップとする。

スティックは絶対値0.6以上で押下、0.4以下で解放し、その間は前の状態を維持する。左右の反転、斜め、NaN／範囲外、ボタン解放、再割当、切断を共通試験で確認。接続元ごとにownerを分け、キーボードや別デバイスを巻き込まず解放する。

Apple公式[GameController](https://developer.apple.com/documentation/GameController/GCController)の仮想プロファイルを利用してデータを生成し、共通変換へ再生した。D-padは方向パッド全体の設定APIを使う必要があり、子ボタンへの単独setValueでは期待した仮想方向状態にならないことも確認した。Appleの上向き正のYは、共通側の上向き負へ変換する。

Nativeの検査コードは別のAPI評価用実行ファイルで、稼働するmacOS／iOSアプリの接続・切断通知やイベント配信へ組み込んではいない。実OSのライブ入力からPlayer／デスクトップへの配送は残作業。Apple側は公式GameController、AndroidはOS入力API、Windows／Linuxを含むJVM側はSDL/LWJGL等を候補とし、環境別バックエンドの最終採用は未決。

## 残る確認と次の作業

1. 起動した入力検証ウィンドウで、Logicalの文字が1回だけ入り、PhysicalでSHIFT＋LがPRINTになることを実キーで確認。ANSI/ISO/JISと少なくとも2配列を比較する。
2. 実コントローラを接続し、押下／解放・斜め・長押し・切断・再接続・複数機器を確認。現在は接続0台。
3. 環境別ライブ入力アダプターを接続し、Windows／Linuxとモバイルの実行確認へ進む。iPhone実機の保留は継続。
4. 対象機種のキー刻印・副刻印とKEY返却値をマニュアル／実機で照合し、モードの最終動作を確定する。

## 再現と結果

`prototypes/foundation`で`python3 tools/import_legacy_keyboard.py /path/to/pokecom2 --check`を実行する。共通試験は`./gradlew :jvmTest --tests '*KeyInputProbeTest' --tests '*ControllerSnapshotProbeTest' :iosSimulatorArm64Test --tests '*KeyInputProbeTest' --tests '*ControllerSnapshotProbeTest' :ui:jvmTest`。

アプリ作成は`:ui:createDistributable`。macOSの作成済みアプリを`PBSessionProbe --input-probe`で起動すると入力ウィンドウが開く。通常起動ではメインのKey input probeボタンから開ける。

`ui/nativeInput/ControllerApiProbe.swift`は`xcrun swiftc -parse-as-library -O -framework GameController`でコンパイルして実行する。iOSは`xcrun --sdk iphonesimulator swiftc -parse-as-library -typecheck -target arm64-apple-ios18.5-simulator`で型検査した。

[試験集計](../../prototypes/foundation/results/key-input-summary.json)、[実行ログ](../../prototypes/foundation/results/key-input-tests.log)、[Native API結果](../../prototypes/foundation/results/controller-api-result.json)を保存した。
