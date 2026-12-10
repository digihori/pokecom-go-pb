# I4-l：Shift＋EXPのπ入力

2026-12-02。Atelierの英字・演算ソフトキーのShift面とEXT＋Shift面にπキーを表示する。旧版の固定キープロファイルでは、EXPの通常／EXT面が指数記号、Shift／EXT＋Shift面がπ。今回のπキーは文字列INPUT欄のカーソル位置に `\PI` を挿入し、確定時に1セルとして扱う。数値INPUTは既存の十進数書式に従う。

πキーの押下には、通常面のEXPと同じキーIDを使う。数値KEYは240、KEY$は通常面の指数記号 `\EX`。BASICの数値定数 `PI` は既存仕様。今回の確認は文字列INPUTへの記号挿入と、アプリの通常面KEY契約を対象とする。

## 検証

単体試験でShift／EXT＋Shiftのπ割当、文字列での1セル化、数値INPUTの欄の維持、通常面のKEY／KEY$を確認した。macOS arm64の通常版ではShift面のπをクリックして `\PI` を入力し、EXEで確定した。BASICの文字列比較が一致した場合だけ代入する `B = 1` を実行状態窓で確認した。解放後の現在値はKEY 0だった。

回帰試験227件と、macOS縮小版のソース実行・同梱JBR・開発用署名の検査に成功した。[結果JSON](../verification/i4l-results.json)。
