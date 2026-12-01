package pb.evaluation

import kotlin.test.*

class NumberPolicyProbeTest {
    @Test fun manualEnvelopeIsSeparateFromTwelveDigitArithmetic() {
        for(sign in listOf("","-")) {
            assertEquals(NumberPolicyProbe.Range.WITHIN,NumberPolicyProbe.classify(sign+"1E-99"))
            assertEquals(NumberPolicyProbe.Range.WITHIN,NumberPolicyProbe.classify(sign+"9.999999999E99"))
            assertEquals(NumberPolicyProbe.Range.BELOW_MINIMUM,NumberPolicyProbe.classify(sign+"9.999999999E-100"))
            assertEquals(NumberPolicyProbe.Range.ABOVE_MAXIMUM,NumberPolicyProbe.classify(sign+"9.9999999991E99"))
            assertEquals(NumberPolicyProbe.Range.ZERO,NumberPolicyProbe.classify(sign+"0"))
        }
        assertEquals(NumberPolicyProbe.Range.BELOW_MINIMUM,NumberPolicyProbe.classify(DecimalMathProbe().evaluate("EXP","-230")))
        assertEquals(NumberPolicyProbe.Range.ABOVE_MAXIMUM,NumberPolicyProbe.classify(DecimalMathProbe().evaluate("POW","10","100")))
    }
    @Test fun roundingModesAndRoundingTimeRemainObservableChoices() {
        val halfUp=ExactDivisionProbe.divide("1.234567890125","1",12,ExactDivisionProbe.Rounding.HALF_UP)
        val halfEven=ExactDivisionProbe.divide("1.234567890125","1",12,ExactDivisionProbe.Rounding.HALF_EVEN)
        val down=ExactDivisionProbe.divide("1.234567890125","1",12,ExactDivisionProbe.Rounding.DOWN)
        assertEquals(0,halfUp.compareTo(DecimalProbe.parse("1.23456789013")))
        assertEquals(0,halfEven.compareTo(DecimalProbe.parse("1.23456789012")))
        assertEquals(0,down.compareTo(halfEven))
        // Immediate vs delayed rounding gives different results. Neither is declared PB policy.
        val immediate=CandidateArithmeticProbe.calculate("-",CandidateArithmeticProbe.calculate("+","100000000000","0.1").toString(),"100000000000")
        val delayed=DecimalProbe.parse("100000000000").add(DecimalProbe.parse("0.1")).subtract(DecimalProbe.parse("100000000000"))
        assertEquals(0,immediate.compareTo(DecimalProbe.parse("0")))
        assertEquals(0,delayed.compareTo(DecimalProbe.parse("0.1")))
    }
}
