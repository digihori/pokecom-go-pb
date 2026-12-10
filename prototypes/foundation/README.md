# 数値・セッション・言語処理の技術試作

製品コードとは分離した評価用KMPプロジェクト。完全なPB互換BASICやPlayerではない。以下は段階ごとの記録で、最新段階では原文位置付きの限定BASICを動かしている。以前の固定命令列も回帰試験用に残す。

- Kotlin 2.4.21 / Gradle 9.5.0 / JDK 21
- bignum 0.3.10 / Coroutines 1.11.0 / Serialization JSON 1.12.0
- JVM、iosSimulatorArm64、iosArm64。Compose 1.12.2の検証用`:ui`を追加済み。Androidアプリは未追加。
- 評価モデル：有効数字12桁、ROUND_HALF_AWAY_FROM_ZERO。PB実機の丸め方として採用したものではない。

## 再現手順

このディレクトリでJDK 21を選択し、macOSではXcodeとiOS Simulatorランタイムを用意する。初回はGradle・依存・Kotlin/Nativeの取得が必要。実機の署名・インストールはこの試作の手順に含めない。

```sh
./gradlew jvmTest iosSimulatorArm64Test linkDebugTestIosArm64 linkReleaseFrameworkIosSimulatorArm64 linkReleaseFrameworkIosArm64 --continue --console=plain
```

**通常試験は現在失敗する。** 除算の既知の不一致を隠さず検出するためであり、成功したビルドとは扱わない。JVMのみの場合は`./gradlew jvmTest`。`--continue`で試験の失敗後も他ターゲットの確認を続ける。

追加精度の診断だけを個別確認する場合：

```sh
./gradlew jvmTest --tests '*GuardedDivision*' iosSimulatorArm64Test --tests '*GuardedDivision*' --console=plain
```

`guardedDivision`は24桁で除算して12桁へ丸める**診断用の別経路**。二重丸めや境界ケースの保証はなく、一般的な修正や本採用と扱わない。通常の`calculate`は元の失敗を再現する。

共通の固定60件はPython標準`decimal`を独立参照として生成し、Kotlin試験へ埋め込んでいる。再生成は`python3 tools/generate_vectors.py`。JVMでは固定seedの1,000件をJava BigDecimalと比較する。生成範囲はPBの数値範囲外も含み、汎用ライブラリを調べるものである。

初回評価時の通常試験は10メソッド（JVM）、8メソッド（iOS）。以後の候補試験を追加している。60件と1,000件はメソッド内の入力件数なので、テストメソッド数とは異なる。診断だけの実行では対象メソッドが絞られる。

試験HTML／XMLと生成Frameworkは`build/`、今回の記録は`results/`。`results`のログは実行時の作業パスを置換して保存している。詳細な評価と残課題は[評価報告](../../docs/develop/foundation-evaluation-results.md)を参照。


## 除算補完の候補を評価する

`ExactDivisionProbe`は整数商・余りと分母の比較で一度だけ丸める。`CandidateArithmeticProbe`は除算のみこれを使用し、加減乗算は元の十進演算を使う評価用の構成。

```sh
python3 tools/generate_division_vectors.py
./gradlew jvmTest --tests '*CandidateArithmetic*' --tests '*ExactDivision*' iosSimulatorArm64Test --tests '*CandidateArithmetic*' --tests '*ExactDivision*' linkReleaseFrameworkIosSimulatorArm64 linkReleaseFrameworkIosArm64 --continue --console=plain
```

Python decimalによる同じ1,000組×3丸め方式の参照値をJVM／iOSで検査する。生成スクリプトはPython標準ライブラリだけを使う。候補用の試験は成功しているが、生ライブラリ除算を含む全件実行には既知の失敗が残る。

追加精度の診断は[二重丸めの反例](../../docs/develop/decimal-division-evaluation.md)で一般解にならないことを確認した。詳細は同文書を参照。


## セッション・LCD・Composeの接続評価

固定の検証命令列を動かすもので、BASICインタープリタではない。UIは検証用の数字キーと操作ボタンのみで、最終的な実機刻印のキーボードではない。

```sh
./gradlew :jvmTest --tests '*SessionProbe*' --tests '*ProbeGlyphs*' --tests '*CandidateArithmetic*' --tests '*ExactDivision*' :iosSimulatorArm64Test --tests '*SessionProbe*' --tests '*ProbeGlyphs*' --tests '*CandidateArithmetic*' --tests '*ExactDivision*' :ui:createDistributable :ui:linkDebugFrameworkIosSimulatorArm64 :ui:linkReleaseFrameworkIosArm64 --continue --console=plain
./gradlew :ui:run
```

macOSの.appは`ui/build/compose/binaries/main/app/PBSessionProbe.app`。試作のパッケージ番号1.0.0はjpackageの条件を満たすためのもので、製品リリース番号とは別。

Simulatorホストは、Frameworkのビルド後に以下で作成できる。インストール・起動はSimulatorで行う。ホストは検証用にiOS 18.5を指定しているが、実行確認は26.5上のみで、製品の最低OSは未決。

```sh
sh ui/iosHost/build-simulator.sh
```

LCDの115字形は旧Pokecom GOの固定テーブルをそのまま利用する。再生成時だけ、確認済みコミットの旧`Lcd.java`を明示的に渡す。元ファイルのハッシュが違う場合は取り込まない。

```sh
python3 tools/import_legacy_glyphs.py /path/to/pokecom2/app/src/main/java/tk/horiuchi/pokecom2/Lcd.java
```

詳細・未確認項目は[セッション・LCD評価報告](../../docs/develop/session-lcd-evaluation.md)を参照。デバッグ画面を閉じた後の再表示は、操作ツールの再接続がタイムアウトしているため確認待ち。


## 原文位置付きBASIC・Android・性能の追加評価

UIは代表的なPBソースを限定解析して動かす構成へ進めた。完全なBASICではなく、未対応の関数・特殊記号等の範囲は[検証続報](../../docs/develop/language-platform-evaluation.md)を参照。

```sh
./gradlew :jvmTest --tests '*Basic*Probe*' --tests '*SessionProbe*' --tests '*ProbeGlyphs*' --tests '*CandidateArithmetic*' --tests '*ExactDivision*' :iosSimulatorArm64Test --tests '*Basic*Probe*' --tests '*SessionProbe*' --tests '*ProbeGlyphs*' --tests '*CandidateArithmetic*' --tests '*ExactDivision*'
./gradlew :sessionBench
```

Android SDKを`ANDROID_HOME`等で指定し、検証用エミュレータを起動した場合：

```sh
./gradlew :connectedAndroidDeviceTest -Pandroid.testInstrumentationRunnerArguments.class=pb.evaluation.BasicProbeTest,pb.evaluation.BasicSessionProbeTest,pb.evaluation.SessionProbeTest,pb.evaluation.ProbeGlyphsTest,pb.evaluation.CandidateArithmeticVectorsTest,pb.evaluation.ExactDivisionProbeTest,pb.evaluation.ExactDivisionVectorsTest
```

デバッグウィンドウの反復確認は、macOSで.app作成後に`PBSessionProbe.app/Contents/MacOS/PBSessionProbe --window-cycle-probe`を実行する。10回の表示・非表示を検査し、結果を標準出力へ出して終了する。

iPhone用のホスト作成は`python3 ui/iosHost/build-device.py --device <device-id>`。既存の適合する開発プロファイル・署名と、既に有効なDeveloper Modeが必要。プロファイル作成や端末登録を自動では行わず、端末情報・署名資産は無視対象の`build/`内だけに置く。今回の実機検証は保留であり、この手順を実機実行済みという意味にしない。

## 特殊記号の境界試作（2026-11-29）

25記号の定義草案と固定したpbsavea原本から対応を生成し、原文位置・意味・実機バイト・旧グリフを分離する試作を追加。JVM34件／iOS Simulatorターゲット33件の選択試験が成功。[結果と再現手順](../../docs/develop/symbol-boundary-evaluation.md)。完全なBASIC→WAV変換器ではなく、BASIC実行系・UIへは未接続。

## 段取り1〜4の追加試作（2026-11-29）

比較エスケープとPRINTの論理LCDセル接続、十進数学関数、数値範囲分類、公開予約語表を使う容量計数を追加した。[結果・制約・参照データ](../../docs/develop/phase14-evaluation.md)。数値関数はBASICパーサー未接続、容量は実機照合前の推定。

## 入力の技術試作（段取り5、2026-11-29）

旧版53キー×5面を取り込み、owner別押下・確定文字・モード状態、Logical/Physical、コントローラ変換、KEY・INPUT・STOPの限定接続を試作した。共通38件×2環境＋PC2件が成功。入力ウィンドウは`--input-probe`で開ける。[結果と残作業](../../docs/develop/key-input-evaluation.md)。実キー・実コントローラの操作と環境別ライブ接続は未確認。

## macOS配布物の評価（段取り6、2026-11-29）

対象をmacOSに絞り、通常／ReleaseアプリとDMGの4経路で起動・同梱JBR・BASIC・窓再表示を確認。共通56件＋PC2件が成功。最低OS表示を13.0へ合わせ、ProGuard後にJBR APIが消える問題を保持ルールで修正した。[結果・再現方法・署名の残課題](../../docs/develop/macos-distribution-evaluation.md)。Developer ID署名・公証、最低OSそのもの・Intelの実行は未確認。
