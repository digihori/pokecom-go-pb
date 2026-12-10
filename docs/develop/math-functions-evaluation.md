# 十進数学関数の方式・精度評価

検証日: 2026-11-29。段取り2の技術試作。PBの丸め・数学関数互換性の採用決定とは分ける。

## 評価方式

| 方式 | 今回の評価 | 判断 |
| --- | --- | --- |
| プラットフォームのDouble関数 | JVMで単純なStrictMath経由の診断比較 | 小数入力・1に近い対数・特殊角などの誤差を確認。旧版固有の特殊角補正を含む実行結果ではない |
| JVM用のBigDecimal数学ライブラリ | 既存調査ではJava依存 | 単独ではiOS共通基盤にならない |
| 既存KMP十進整数＋小さな数学関数層 | commonMainで実装し、JVM／iOS Simulatorターゲットで検証 | 精度の実現性とReleaseでの速度改善を確認。実機性能と全範囲の精度保証を条件に、製品方式は未確定 |
| 別KMPライブラリ・Nativeライブラリ | 必要関数・性能・ライセンスを含む候補 | 今回新しい実行時依存は追加していない。乗換えは未決 |

試作は既存のionspin bignum 0.3.10の整数・十進表現と、前段で検証した整数商／余りによる除算を使う。sqrtの反復、対数の縮約と級数、指数関数の縮約・級数と二乗、三角関数の範囲縮約と級数、逆三角関数の恒等式を組み合わせた。値の計算にDoubleを使わず、除算ライブラリの既知問題を通らない。

関数層を自作する方式には維持・精度検証の負担がある。本試作の成功をもって、この方式を製品へ採用すると決定しない。数学式の参照は[NIST DLMFの対数級数](https://dlmf.nist.gov/4.6)・[三角関数級数](https://dlmf.nist.gov/4.19)。既存ライブラリのコードをコピーしたものではない。

## 参照値と試験

対象はSQR、LN、LOG、EXP、SIN/COS/TAN、ASN/ACS/ATN、整数・非整数POW。DEG/RAD/GRAD、正負・0・1、1近傍、逆三角関数の端点、極近傍、1E-99・9.999999999E99などを含む128例。

独立した[mpmath 1.3.0](https://mpmath.org/doc/current/)を一時環境へ取得し、80桁と120桁で計算した後、Python Decimalで12桁HALF_UPへ丸めた結果が一致することを検査して参照データを生成した。mpmathは製品・KMPの依存には追加していない。

試作の作業精度36桁・48桁の両方で、128例の12桁結果が参照値と一致した。両環境で同じ共通試験を実施した。これは試験集合についての一致であり、全入力の正しい丸めの証明ではない。

桁境界の丸め方式と時点は別試験にした。HALF_UPとHALF_EVENで結果が変わる例、および各演算で12桁にする場合と保持して最後に丸める場合で差が出る例を保存。試作の12桁HALF_UPをPB仕様へ採用していない。

## 範囲・エラー・表示

入力の仮数・指数・反復回数に検証用の上限がある。作業精度は36〜60桁、関数の主入力は指数±99以内、EXP引数は絶対値230以下、三角関数の引数は変換後絶対値1E12ラジアン以下、POWの指数は絶対値1000以下。負数の非整数べき、0の0乗／負数乗は拒否。TANは正確なDEG/GRADの極と、cosの絶対値1E-24以下を拒否する。これらは試作の保護条件で、実機の許容範囲やエラー規則ではない。

マニュアル転記の範囲を`ZERO / WITHIN / BELOW_MINIMUM / ABOVE_MAXIMUM`へ分類する別処理を試作し、上下限の正負と直前直後を検査した。数学関数の結果にも範囲判定が別途必要な例を確認。アンダーフローを0にするか、範囲検査をいつ行うか、エラー番号は未決。

数値表示の正式な整形は未実装。12桁の内部演算、10桁等の表示規則、12文字のLCDを同一視しない。[不足台帳](compatibility-gap-register.md)に照合事項を整理した。

## 性能と採用条件

最終測定は以下のとおり。各行は128例を順に評価した診断値であり、平均や最悪時間の保証ではない。

| 環境 | 36桁・合計 | 48桁・合計 | 1例の最大（36桁／48桁） |
| --- | --- | --- | --- |
| JVM | 417ms | 488ms | 約28ms／16ms |
| Native Debug・Simulatorターゲット | 15,095ms | 29,922ms | 約496ms／1,022ms |
| Native Release・Simulatorターゲット | 579ms | 1,169ms | 約20ms／40ms |

DebugとReleaseを分けたことで、Nativeが製品で常に遅いという結論を避けられた。Releaseでは精度を維持して速度が改善し、今回の集合では暫定100ms目標より短い。実iPhone・負荷時・全入力の保証ではない。関数をセッションactorへ組み込む際は長い計算の中断・結果反映単位を引き続き検討する。今回、数学関数を限定BASICパーサーへ追加する変更はしていない。

単純なDouble経由の診断比較では128例中18例の12桁結果が参照値と異なった。1近傍の対数・特殊角・極近傍を含む。旧アプリの特殊角補正の効果を測った結果ではなく、「BigDecimalへ戻せばDoubleの影響がなくなる」という判断を避けるための比較。

最終試験の実測・関数別最大時間は[集計](../../prototypes/foundation/results/phase14-summary.json)、Releaseの[実行ログ](../../prototypes/foundation/results/phase14-release-tests.log)へ保存。テスト構成・キャッシュ・ホスト負荷の影響を受ける診断値。

## 再現

Releaseは`./gradlew :iosSimulatorArm64ReleaseTest --tests '*MathFunctionsProbeTest'`で再現する。通常の共通試験は、`prototypes/foundation`で、`./gradlew :jvmTest --tests '*MathFunctionsProbeTest' --tests '*MathDoubleBaselineProbeTest' --tests '*NumberPolicyProbeTest' :iosSimulatorArm64Test --tests '*MathFunctionsProbeTest' --tests '*NumberPolicyProbeTest'`を実行する。参照値再生成はmpmath 1.3.0を利用できるPython環境で`python3 tools/generate_math_vectors.py`。

[参照データ](../../prototypes/foundation/results/math-reference-vectors.json)と生成スクリプトを保存した。次の判断は「十進計算は実現可能、Release速度は改善確認、実機性能・全範囲精度・PB規則の照合を条件に方式を確定」とする。
