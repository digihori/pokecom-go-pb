# 開発資料

[日本語README](../../README.ja.md) · [English README](../../README.md) · [使い方](../first-edition.md)

実装記録と技術検証には、作成時点の仕様・配布候補・検証環境を記載しています。

- [ソースからの起動、ビルド、テスト、DMG生成](build.md)
- [PB系のWAV出力とFA-3での実機検証](cassette-wav-output.md)
- [Web Converter 拡張設計・作業手順・スレッド間の引き継ぎ](https://github.com/digihori/pokecom-go-converter/blob/main/docs/README.md)
- [参照資料](../references/)と[検証ログ・データ](../verification/)

## 配布と引き継ぎ

- Google Play掲載素材 · [アプリアイコン](../google-play/app-icon.png) · [フィーチャーグラフィック](../google-play/feature-graphic.png)
- [次スレッドへの引き継ぎ（2026-12-02）](handoff-2026-12-02.md)
- [I6-a：初回配布候補と検証範囲](implementation-i6a.md)
- [I6-b：開発用DMGの自動検証](implementation-i6b.md)
- [macOS・配布物の技術検証（段取り6）](macos-distribution-evaluation.md)

## 仕様と設計

- [Pokecom GO PB 基本設計](basic-design.md)
- [BASIC詳細仕様 — pokecom2実装基準](basic-specification.md)
- [ソース表記・アプリ内表現・実機コードの分離案](code-representation-proposal.md)
- [PB互換仕様の不足・確認台帳](compatibility-gap-register.md)
- [システム設計・実装計画](design-and-implementation-plan.md)
- [デスクトップの画面構成と外部エディタ・AI連携](desktop-experience.md)
- [技術検証後の基本設計・初回実装方針](implementation-baseline.md)
- [追加インプット記録](input-notes.md)
- [Pokecom GO PB 要求仕様検討](requirements-discussion-2026-11-03.md)
- [Pokecom GO PB 要求仕様](requirements.md)
- [技術選定 第2段階 — 実行制御・保存・周辺連携](technology-selection-details.md)
- [主要技術の選定](technology-selection.md)

## 技術検証

- [除算の切り分けと補完候補の評価](decimal-division-evaluation.md)
- [共通数値基盤の技術試作・初回評価結果](foundation-evaluation-results.md)
- [キー入力・コントローラの技術検証（段取り5）](key-input-evaluation.md)
- [言語処理・環境・停止応答の検証記録（続報）](language-platform-evaluation.md)
- [十進数学関数の方式・精度評価](math-functions-evaluation.md)
- [技術検証：段取り1〜4の結果](phase14-evaluation.md)
- [ステップ数・メモリ計数の評価](program-memory-evaluation.md)
- [セッション制御・固定LCD・Compose接続の技術検証](session-lcd-evaluation.md)
- [特殊記号・境界変換の技術検証](symbol-boundary-evaluation.md)
- [バージョン構成と数値・iOS共通基盤の評価計画](version-and-foundation-evaluation.md)

## 実装記録

- [I1：製品用の最小枠組み](implementation-i1.md)
- [I2：外部ソースから実行・読解まで](implementation-i2.md)
- [I3-a：数値比較・条件分岐・サブルーチン](implementation-i3a.md)
- [I3-b：FOR／NEXTとループ状態](implementation-i3b.md)
- [I3-c1：数値方針・範囲分類・LCD表示](implementation-i3c1.md)
- [I3-c2：整数べき乗・基本関数・閉じ括弧省略](implementation-i3c2.md)
- [I3-c3：SQR・LOG・LN・EXP](implementation-i3c3.md)
- [I3-c4：角度モード・三角／逆三角関数](implementation-i3c4.md)
- [I3-c5：PI・RND・RAN#と再現用乱数状態](implementation-i3c5.md)
- [I3-c6：実数指数のべき乗](implementation-i3c6.md)
- [I3-d1：文字変数・文字列連結・表示](implementation-i3d1.md)
- [I3-d2：文字列INPUTと型付き入力要求](implementation-i3d2.md)
- [I3-d3：LEN・MID／MID$と数値・文字列の共通解析基盤](implementation-i3d3.md)
- [I3-d4：PB文字順の文字列比較](implementation-i3d4.md)
- [I3-d5：文字列全体のVAL変換とSTR$の十進文字化](implementation-i3d5.md)
- [I3-d6：KEY／KEY$と入力元別の押下状態](implementation-i3d6.md)
- [I4-a：PC入力方式と数値ソフトキー](implementation-i4a.md)
- [I4-b：PhysicalのShift面](implementation-i4b.md)
- [I4-c：Physicalの関数面](implementation-i4c.md)
- [I4-d：PhysicalのEXT面](implementation-i4d.md)
- [I4-e：英字・演算ソフトキー](implementation-i4e.md)
- [I4-f：英字・演算ソフトキーの修飾面](implementation-i4f.md)
- [I4-g：ソフトキーによるINPUT欄の編集](implementation-i4g.md)
- [I4-h：文字列INPUTのPBセル編集](implementation-i4h.md)
- [I4-i：文字列INPUTのINS](implementation-i4i.md)
- [I4-j：ANSソフトキー](implementation-i4j.md)
- [I4-k：EXPソフトキー](implementation-i4k.md)
- [I4-l：Shift＋EXPのπ入力](implementation-i4l.md)
- [I4-m：上下ソフトキー](implementation-i4m.md)
- [I5-a：旧改行の取込と読込候補の診断](implementation-i5a.md)
- [I5-b：実行速度の設定保存](implementation-i5b.md)
- [I5-c：Windows-31J旧ソースの取込](implementation-i5c.md)
- [I5-d：実機容量目安を超えるソースの制作回帰](implementation-i5d.md)
- [I5-e：Atelierの推定容量表示](implementation-i5e.md)
- [I5-f：読込時の競合判定](implementation-i5f.md)
- [I5-g：別名保存の上書き確認](implementation-i5g.md)
