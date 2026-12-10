# I4-a：PC入力方式と数値ソフトキー

2026-12-02。I3-d6の通常面KEY／KEY$とowner契約を土台に、I4の最初の区切りとしてAtelierのメイン画面に入力方式切替と数値ソフトキーを追加した。

## 採用範囲

| 入力経路 | KEY／KEY$用の保持 | INPUTへの文字・操作 |
| --- | --- | --- |
| PC Logical（起動時の既定） | OSが押下イベントで報告したASCII文字を通常面のキーIDへ対応付ける。英小文字は大文字のキーIDに対応する | INPUT欄は既存のOS／Composeテキスト経路で文字を受け取る。大文字・小文字の入力はOSの結果に従う |
| PC Physical | JBRが報告するUS位置をPBキーIDへ対応付ける。Enter、Escape、矢印、Delete／Backspaceは共通の仮想制御キーを使う | フォーカス中のINPUT欄では、対応する押下から通常面の文字を選択位置へ挿入し、KEY_TYPEDによる二重挿入を抑止する。最初のSHIFT面サンプルはShift＋LのPRINTで、KEYは76、KEY$はL |
| 数値ソフトキー | 0〜9、小数点、マイナス、EXE、STOPをポインター押下中に独立ownerで保持する | INPUT中は数字・小数点・マイナスを選択位置に挿入。EXEは既存の型付き入力検査を経て確定し、STOPは実行を命令境界で一時停止する |

PCのEnterとEscapeも、それぞれINPUT確定と実行中の一時停止に接続した。文字変換・確定・停止をデスクトップ側の操作として分け、セッションは従来どおりKeyDown／KeyUpとSupplyInput／Pauseを別コマンドとして扱う。入力要求IDと実行IDの検査を維持する。Physicalの文字挿入とEXE／STOPは最初の押下で1回。Logicalの文字リピートはOS側の入力動作に従う。

入力方式の変更とCtrl／Cmd／AltショートカットではPCのownerを解放する。メイン窓のフォーカス喪失と橋渡しの終了では、その窓のPC・ソフトキーownerを解放する。ソフトキーはポインターの解放・キャンセルでも解放する。解放コマンドには押下のownerを使い、文字や修飾面を再変換しない。コア／セッション側のLOAD・Close・SetForeground(false)時の全解放契約も引き続き適用される。

Physicalの依存はデスクトップのみの公開API `org.jetbrains.runtime:jbr-api:1.9.0`。JBR Keyboardサービスがない場合はLogicalを既定とし、Physicalの選択を無効にする。サービスがあっても個別イベントのUS位置取得が未対応または未定義の場合、文字キーのポーリング・Physical挿入を省略する。一般のAWT仮想キーコードで文字の位置を推測する処理は置かない。貼り付けや矢印・削除などは標準INPUT欄の機能を使う。縮小版では試作で検証したProGuard設定を採用し、JBRがサービス検出に用いる型・メソッド・注釈を保持する。

## 検証対象と残課題

デスクトップの単体試験は、Logicalの文字対応、PhysicalのUSコード欠落時、SHIFT挿入と通常面KEYの独立、押下時のownerでの解放を対象とする。配布アプリのソース実行チェックには、自窓・別窓の合成AWTイベント、切替時の解放、PhysicalのKEY_TYPED抑止、リピート抑止、EXE／STOPの操作配送、同梱ランタイムでのKeyboardサービスの有無を追加した。合成イベントは画面の橋渡しへ直接送り、US位置を注入する。

コア138件・セッション57件・デスクトップ15件の計210件に成功した。macOS arm64の通常版・縮小版は同梱JBRでKeyboardサービスを利用でき、ソース実行チェックと開発用署名の検査に成功した。縮小版の基盤チェック、旧版の53キー×5面、115ドットパターンと25記号対応の照合も成功した。縮小版を最初に試した際はKeyboardサービスが取得できず、ProGuardの保持設定を追加して再検証した。[結果JSON](../verification/i4a-results.json)・[ビルドログ](../verification/i4a-build.log)。

追試ではmacOSの日本語入力ソースで、PhysicalのShift＋L、Logicalの小文字、PCとソフトキーの入力確定、一時停止、再RUN後の入力欄を確認した。PhysicalのINPUT欄はIME接続を止め、押下経路から文字を受け取る。[macOS入力追試](../verification/i4a-macos-input.md)。実キーボードの複数配列、デッドキー、押下中のウィンドウ移動は持ち越す。53キーの実機刻印と全SHIFT／EXT／関数面、PB対話編集・制御文字、STOPの実機との照合、実コントローラ、他OSとiPhone実機も後続範囲とする。

PhysicalのShift面は[I4-b](implementation-i4b.md)で33キー分の文字挿入へ拡張した。
