# I4-b：PhysicalのShift面

2026-12-02。AtelierのPhysicalで、Shift＋Lの試験的な割当を旧版由来の33キー分の文字挿入へ拡張した。対象は現在のINPUT欄に絞った。英字位置26個と空白・小数点・演算子7個を、固定コミットの `Keyboard.java` と `Common.java` から生成した試作プロファイルのShift面に照合した。

| 入力例 | INPUT欄の結果 |
| --- | --- |
| Shift＋Q、Shift＋W | `!`、`"` |
| Shift＋M、Shift＋L | `INPUT`、`PRINT` |
| Shift＋X | `STOP` を文字列として挿入する |
| Shift＋等号 | `\NE` を挿入する。文字列INPUTの確定時にPBの1セルとして扱う |
| Shift＋小数点 | `^` |
| Shift＋数字 | 旧版の割当はページ選択。現在の入力欄では編集操作を発行しない |

押下は従来どおり通常面をKEY／KEY$へ渡す。Shift＋等号の保持中は数値61と文字 `=`。Escape／ソフトSTOPは一時停止、Enter／ソフトEXEはINPUT確定。この区切りでは入力欄へ命令名を挿入できるため、旧版で命令を割り当てたキーのうち、現在の処理系で未対応の `DEFM` なども文字として入る。ソースの編集や実行命令の追加は含まない。

## 検証

固定コミット由来の53キー×5面を再照合し、採用した33件のキーID・Shift面ラベルが全件一致した。単体試験ではShift＋XとSTOP操作の区別、Shift＋数字の通常面と編集の扱い、比較記号の1セル化と通常面KEYの維持を検査した。

macOS arm64の通常版を日本語入力ソースで開き、画面にShift＋Mで `INPUT` が1回入り、続けたShift＋4で文字が増えないことを確認した。次の文字列INPUTでShift＋XとShift＋等号を押すと `STOP\NE` が入り、実行状態は継続した。Enterで確定し、次の数値INPUTに進んだ。

回帰試験は計212件に成功した。macOSの通常版・縮小版の生成、縮小版のソース実行・同梱JBR・開発用署名検査も成功した。[検証結果JSON](../verification/i4b-results.json)。

EXT／関数面、ソフトキーのShift面、ページ・INS操作、実機刻印と実機互換性、複数の実キーボード配列は引き続き確認対象。

関数面は[I4-c](implementation-i4c.md)でPhysicalのF3操作に接続した。
