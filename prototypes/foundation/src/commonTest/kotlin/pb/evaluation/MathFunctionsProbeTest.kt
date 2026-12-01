package pb.evaluation

import kotlin.test.*
import kotlin.time.TimeSource

class MathFunctionsProbeTest {
    @Test fun independentReferencesAtTwoWorkPrecisions() {
        for(precision in listOf(36,48)) {
            val math=DecimalMathProbe(precision)
            val start=TimeSource.Monotonic.markNow()
            val maximumMicros=mutableMapOf<String,Long>()
            for(v in MathProbeVectors.cases) {
                val caseStart=TimeSource.Monotonic.markNow()
                val actual=math.evaluate(v.function,v.input,v.right,DecimalMathProbe.Angle.valueOf(v.angle))
                val elapsed=caseStart.elapsedNow().inWholeMicroseconds
                maximumMicros[v.function]=maxOf(maximumMicros[v.function] ?: 0,elapsed)
                assertEquals(0,DecimalProbe.parse(v.expected).compareTo(DecimalProbe.parse(actual)),"p=$precision $v actual=$actual")
            }
            println("PB_MATH precision=$precision cases=${MathProbeVectors.cases.size} elapsedMs=${start.elapsedNow().inWholeMilliseconds} maximumMicros=$maximumMicros")
        }
    }
    @Test fun domainsBoundsAndPolesAreExplicit() {
        val math=DecimalMathProbe()
        for((f,x,y) in listOf(Triple("SQR","-1",null),Triple("LN","0",null),Triple("LOG","-1",null),Triple("ASN","1.01",null),Triple("ACS","-1.01",null),Triple("EXP","231",null),Triple("SIN","1E13",null),Triple("POW","-2","0.5"),Triple("POW","0","0"),Triple("POW","0","-1"),Triple("POW","2","1001"))) {
            assertFailsWith<IllegalArgumentException>("$f $x $y") {math.evaluate(f,x,y)}
        }
        assertFailsWith<IllegalArgumentException> {math.evaluate("TAN","90",angle=DecimalMathProbe.Angle.DEG)}
        assertFailsWith<IllegalArgumentException> {math.evaluate("TAN","100",angle=DecimalMathProbe.Angle.GRAD)}
    }
}
