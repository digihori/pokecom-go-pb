package org.digihori.pb.core

import kotlin.test.*

class NumberFormatterTest {
    private fun n(text: String) = DecimalValue.parse(text)!!
    private fun show(text: String, rounding: DecimalRounding = DecimalRounding.HALF_UP) = DevelopmentNumberFormatter(rounding).format(n(text))
    @Test fun setFormatsDirectAndProgramResultsWithDifferentE0Precision() {
        val formatter = DevelopmentNumberFormatter()
        val number = DecimalValue.parse("1.23456789123")!!
        val e0 = PbNumberFormat.Exponential(0)
        assertEquals(formatter.format(number, PbNumberFormat.Exponential(8)).readable, formatter.format(number, e0).readable)
        assertEquals("1.234567891E+00", formatter.format(number, e0, program = true).readable)
        assertEquals("1.23", formatter.format(number, PbNumberFormat.Fixed(2)).readable)
        assertEquals("1.20", formatter.format(DecimalValue.parse("1.2")!!, PbNumberFormat.Fixed(2)).readable)
    }

    @Test fun normalNumbersRemoveCosmeticZerosAndPreserveStoredValues() {
        for ((input, expected) in listOf("2.50" to "2.5", "-0.000" to "0", "0.1" to "0.1", "1234567890" to "1234567890",
            "0.333333333333" to "0.3333333333", "-0.333333333333" to "-0.333333333", "123456789.51" to "123456789.5")) {
            val result = show(input)
            assertEquals(expected, result.readable, input); assertTrue(result.text.length <= 12)
            assertEquals(input, result.value.text)
            assertEquals(NumberNotation.NORMAL, result.notation)
        }
        assertFalse(show("2.50").rounded)
        assertTrue(show("0.333333333333").rounded)
    }
    @Test fun scientificOutputUsesLogicalExponentCellsAndTwoDigits() {
        for ((input, expected, sign) in listOf(Triple("1E99", "1E+99", PbSymbol.POSITIVE_EXPONENT),
            Triple("1E-99", "1E-99", PbSymbol.NEGATIVE_EXPONENT), Triple("-1E99", "-1E+99", PbSymbol.POSITIVE_EXPONENT),
            Triple("0.00001", "1E-05", PbSymbol.NEGATIVE_EXPONENT), Triple("123456789012", "1.2345679E+11", PbSymbol.POSITIVE_EXPONENT))) {
            val result = show(input)
            assertEquals(expected, result.readable); assertEquals(NumberNotation.SCIENTIFIC, result.notation)
            assertTrue(result.text.length <= 12)
            assertEquals(PbCharacter.Special(sign), result.text[result.text.length - 3])
        }
    }
    @Test fun signAndWidthCanRequireScientificNotationAndCarryIsReconsidered() {
        assertEquals(NumberNotation.SCIENTIFIC, show("-1000000000").notation)
        assertEquals(NumberNotation.SCIENTIFIC, show("0.0001234567891").notation)
        assertEquals("1E+10", show("9999999999.9").readable)
        assertEquals("-1E+09", show("-999999999.5").readable)
        assertEquals("1.2345679E+20", show("1.23456794996E20").readable) // Avoid normal->scientific double rounding.
    }
    @Test fun roundingModesAlsoApplyAtTheDisplayBoundary() {
        assertEquals("0.1234567891", show("0.12345678905").readable)
        assertEquals("0.123456789", show("0.12345678905", DecimalRounding.HALF_EVEN).readable)
        assertEquals("0.123456789", show("0.12345678909", DecimalRounding.TOWARD_ZERO).readable)
        assertEquals("-0.123456789", show("-0.1234567885").readable)
        assertEquals("-0.123456788", show("-0.1234567885", DecimalRounding.HALF_EVEN).readable)
    }
    @Test fun rangeAndDisplayCarryMarkersDoNotInventPbErrorsOrUnderflow() {
        for (input in listOf("1E100", "-1E100", "1E-100", "-1E-100")) {
            val result = show(input)
            assertEquals("RANGE?", result.readable); assertEquals(NumberNotation.RANGE_MARKER, result.notation)
            assertEquals(input, result.value.text)
        }
        val top = show("9.999999999E99")
        assertEquals(NumberRange.WITHIN, top.range); assertEquals("DISPLAY?", top.readable)
        assertEquals(NumberNotation.UNRESOLVED_CARRY, top.notation)
        assertEquals("9.9999999E+99", show("9.999999999E99", DecimalRounding.TOWARD_ZERO).readable)
    }
    @Test fun printUsesFormatterWhileTextAndVariablesRemainIndependent() {
        val d = SourceDocument(SourceId("numbers"), SourceRevision(1), "10 A=1/3:PRINTA:PRINT\"2.50\":END")
        val m = ExecutionMachine(BasicCompiler.compile(d).program!!)
        m.step(); val numeric = assertIs<ExecutionEffect.Output>(m.step())
        assertEquals("0.3333333333", numeric.number!!.readable)
        assertEquals(0, EvaluationArithmetic().compare(n("0.333333333333"), m.snapshot().variables[VariableId("A")]!!))
        val text = assertIs<ExecutionEffect.Output>(m.step())
        assertNull(text.number); assertEquals(4, text.text.length)
    }
    @Test fun invalidHostNumberInputIsRejectedWithoutLosingTheInputContinuation() {
        val d = SourceDocument(SourceId("input"), SourceRevision(1), "10 INPUTA:PRINTA:END")
        val m = ExecutionMachine(BasicCompiler.compile(d).program!!); m.step()
        assertFalse(m.acceptInput(n("1E1001"))); assertEquals(InputTarget.Numeric(VariableId("A")), m.snapshot().input)
        assertTrue(m.acceptInput(n("1E100"))) // Manual-range policy is classification only.
        val result = assertIs<ExecutionEffect.Output>(m.step())
        assertEquals(NumberRange.ABOVE_MAXIMUM, result.number!!.range)
    }
}
