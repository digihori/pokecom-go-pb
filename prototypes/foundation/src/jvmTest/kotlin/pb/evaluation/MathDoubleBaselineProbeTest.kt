package pb.evaluation

import kotlin.test.*

/** Diagnostic: naive platform Double math, not a run of old pokecom2's special-angle paths. */
class MathDoubleBaselineProbeTest {
    @Test fun compareNaiveDoubleWithIndependentDecimalReferences() {
        var mismatches=0; val examples=mutableListOf<String>()
        for(v in MathProbeVectors.cases) {
            val x=v.input.toDouble();val factor=when(v.angle) {"DEG"->Math.PI/180;"GRAD"->Math.PI/200;else->1.0}
            val result=when(v.function) {
                "SQR"->StrictMath.sqrt(x);"LN"->StrictMath.log(x);"LOG"->StrictMath.log10(x);"EXP"->StrictMath.exp(x)
                "SIN"->StrictMath.sin(x*factor);"COS"->StrictMath.cos(x*factor);"TAN"->StrictMath.tan(x*factor)
                "ASN"->StrictMath.asin(x)/factor;"ACS"->StrictMath.acos(x)/factor;"ATN"->StrictMath.atan(x)/factor
                "POW"->StrictMath.pow(x,v.right!!.toDouble());else->error("Unknown")
            }
            val rounded=DecimalProbe.parse(result.toString()).roundSignificand(DecimalProbe.mode)
            if(rounded.compareTo(DecimalProbe.parse(v.expected))!=0) {
                mismatches++;if(examples.size<12) examples+="${v.function}(${v.input},${v.angle}) expected=${v.expected} actual=$rounded"
            }
        }
        println("PB_DOUBLE_BASELINE cases=${MathProbeVectors.cases.size} mismatches=$mismatches\n"+examples.joinToString("\n"))
        assertTrue(mismatches>0,"Fixture set must expose limitations of a naive Double fallback")
    }
}
