# I4-d：PhysicalのEXT面

2026-12-02。AtelierのPhysicalを選ぶとEXTボタンが表示される。EXTをオンにすると英字位置で小文字、Shiftを併用すると特殊記号や句読点をINPUT欄に挿入する。Logicalへ切り替えるとEXTは解除される。INPUT要求が変わっても、Physicalを使い続ける間はEXTの選択を引き継ぐ。

旧版由来のEXT面42件とEXT＋Shift面32件を接続した。F3との同時押下では、試作の面選択に合わせてEXTを優先する。入力例はAで `a`、Shift＋Aで `\CI`（丸印）、Shift＋Rで `\\`（バックスラッシュ1セル）。文字列INPUTは既存のエスケープ表記を解釈する。EXT中のPC小数点とEXT＋Shift＋数字では文字を挿入しない。小数点を入力する場合はEXTを解除するか、数値ソフトキーの小数点を使う。

BASICのKEY／KEY$は通常面のキーを読む。EnterとEscapeは既存の確定・一時停止を使う。数値ソフトキー、実機のMODE＋小数点、Shift＋数字のページ選択、実機の刻印・配列照合は別の作業範囲。

## 検証

固定コミット由来の53キー×5面を再照合し、接続したEXTとEXT＋Shiftの文字がすべて旧版プロファイルに対応することを確認した。テストは面の優先順位、通常面KEY、未割当、小文字、特殊記号とバックスラッシュの1セル化を扱う。

macOSの通常版を日本語入力ソースで開き、EXTのA、Shift＋A、Shift＋Rで `a\CI\\` が入力欄に表示され、Enterで次のINPUTへ進むことを確認した。Logicalを経由してPhysicalに戻し、Aを押すと大文字 `A` が入った。検証はネイティブUI自動操作で実施し、実キーボードの複数配列は今後の確認対象。

回帰試験は計215件に成功した。macOS arm64の通常版・縮小版を生成し、縮小版のソース実行・同梱JBR・開発用署名検査も成功した。[結果JSON](../verification/i4d-results.json)。

長押し中のウィンドウ移動と入力元別解放は[macOS入力の追加検証](../verification/i4-macos-input-followup.md)を参照する。
