# I4-i：文字列INPUTのINS

2026-12-02。AtelierにINSソフトキーを追加した。Physicalの通常／Shift系では、Shift＋BackspaceまたはShift＋Deleteでも操作できる。文字列INPUT中にカーソル位置へ空白1セルを差し込み、カーソルをその空白の位置に残す。末尾では入力は変わらない。

旧版の固定コミット `9deb46a3c37c6cc2ae860cfc42df4297a4cf3988` の `Keyboard.java` と `Lcd.java` を照合した。旧版のShift＋DELはINS操作であり、LCDバッファの途中に空白を差し込む。Atelierでは現在のデスクトップ入力欄にこの操作を適用する。カーソルや選択開始がPBセルの途中にあれば先頭境界を使う。選択中の内容は保持する。その後の入力は既存の挿入動作に従う。文字列の容量は従来どおりEXEで検査する。

INSのソフトボタンとShift＋DELは、押下を通常面のDELとして扱う。数値KEYは29、KEY$の制御キーとしての扱いも既存の契約に従う。数値INPUTへのINS編集、実機のLCD・編集モード全体、MODE／ページ操作は後続範囲。

## 検証

単体試験で、丸印セル途中からのINS、カーソル位置、末尾と数値INPUTの動作、EXT／関数面での優先順位、数値KEYの通常面を確認した。macOS通常版では `A\CIB` に対し、末尾でINS、左カーソル、INS、7を順に操作して `A\CI7 B` となり、EXEで次のINPUTへ進んだ。Physicalでは `AB` の間でShift＋Backspaceを押し、`A B` になった。

回帰試験224件と、macOS縮小版のソース実行・同梱JBR・開発用署名の検査に成功した。[結果JSON](../verification/i4i-results.json)。
