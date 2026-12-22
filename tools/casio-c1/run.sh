#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git archive HEAD | tar -x -C "$work"
cp tools/casio-c1/* "$work/"
cd "$work"
gradleWeb() { ./gradlew -PincludeWeb=true -PincludePlayer=false "$@"; }
gradleWeb :web-converter:localDist :pb-core:jvmTest :pb-session:jvmTest
node web-converter/test.cjs
mkdir samples
node compare.cjs generate "$@"
cp Probe.kt pb-session/src/commonMain/kotlin/
mkdir -p pb-session/src/jvmTest/kotlin
cat >pb-session/src/jvmTest/kotlin/C1Test.kt <<'KT'
import java.io.File
import kotlin.test.Test

class C1Test {
    @Test fun compare() {
        File("../samples").listFiles()!!.filter { it.extension == "wav" }.forEach {
            File(it.path + ".jvm").writeText(probe(it.readBytes(), it.name.startsWith("110")))
        }
    }
}
KT
cat >>web-converter/src/jsMain/kotlin/Converter.kt <<'KT'

@JsExport
fun c1(bytes: ByteArray, v2: Boolean) = probe(bytes, v2)

@JsExport
fun recode(source: String, all: Boolean, v2: Boolean): Boolean {
    val model = if (v2) PbCassetteModel.PB110 else PbCassetteModel.PB100
    val blocks = PbCassette.encode(source, "TEST", true, all, model)
    val p = PbWav.decodeProgram(PbWav.encodeSegments(blocks, model), model = model)
    return p.banks == ProgramBankFile.decode(source)
}
KT
gradleWeb :web-converter:localDist :pb-session:jvmTest --tests C1Test
node compare.cjs verify
