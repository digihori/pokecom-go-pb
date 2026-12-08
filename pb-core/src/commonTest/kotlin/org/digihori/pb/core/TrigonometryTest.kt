package org.digihori.pb.core

import kotlin.test.*

class TrigonometryTest {
    private fun n(text: String) = DecimalValue.parse(text)!!
    private fun number(expected: String, actual: DecimalValue) = assertEquals(0, EvaluationArithmetic().compare(n(expected), actual), "Expected $expected actual ${actual.text}")
    private fun program(text: String): CompiledProgram {
        val result = BasicCompiler.compile(SourceDocument(SourceId("trig"), SourceRevision(13), text))
        assertTrue(result.diagnostics.isEmpty(), result.diagnostics.toString()); return result.program!!
    }
    @Test fun allAnglesAndRoundingPoliciesMatchIndependentMpmathVectors() {
        assertTrue(trigReferences.size > 400)
        for (row in trigReferences) {
            val arithmetic = EvaluationArithmetic(ArithmeticPolicy(12, row.rounding))
            val actual = arithmetic.function(row.function, n(row.input), row.angle)
            assertEquals(0, arithmetic.compare(n(row.expected), actual), row.toString()+" actual="+actual.text)
        }
    }
    @Test fun modeChangesExpressionContextWithoutLeakingIntoAnotherMachine() {
        val m = ExecutionMachine(program("10 A=SIN30:MODE5:B=SIN1:MODE6:C=ASN1:MODE4:D=TAN45:END"))
        assertEquals(AngleUnit.DEG, m.snapshot().angleUnit)
        m.step(); val deg = m.snapshot(); number("0.5", deg.variables[VariableId("A")]!!)
        m.step(); assertEquals(AngleUnit.RAD, m.snapshot().angleUnit)
        m.step(); number("0.841470984808", m.snapshot().variables[VariableId("B")]!!)
        while (!m.snapshot().finished) m.step()
        number("100", m.snapshot().variables[VariableId("C")]!!); number("1", m.snapshot().variables[VariableId("D")]!!)
        assertEquals(AngleUnit.DEG, deg.angleUnit)
        assertEquals(AngleUnit.DEG, ExecutionMachine(program("10 END")).snapshot().angleUnit)
    }
    @Test fun modeNumericConversionNoOpsAndInvalidModesHaveExplicitBoundaries() {
        val m = ExecutionMachine(program("10 MODE5.9:MODE8:MODE(4+2):MODE3:END"))
        repeat(2) { m.step() }; assertEquals(AngleUnit.RAD, m.snapshot().angleUnit)
        m.step(); assertEquals(AngleUnit.GRAD, m.snapshot().angleUnit)
        val failed = assertIs<ExecutionEffect.Failed>(m.step())
        assertEquals("INVALID_MODE", failed.diagnostic.code); assertEquals(AngleUnit.GRAD, m.snapshot().angleUnit)
        assertEquals("3", m.program.source.slice(failed.diagnostic.span!!))
        val printer = ExecutionMachine(program("10 MODE7"))
        assertEquals(9, assertIs<ExecutionEffect.Failed>(printer.step()).diagnostic.pbErrorNumber())
        val parsed = BasicCompiler.compile(SourceDocument(SourceId("bad-mode"), SourceRevision(0), "10 MODE4+1"))
        assertNull(parsed.program)
    }
    @Test fun argumentScopeAndNegativeValuesMatchSignedAtomRules() {
        val m = ExecutionMachine(program("10 A=SIN-30+1:B=ASN-0.5:C=ATN-1:D=COS0+2:END"))
        while (!m.snapshot().finished) m.step()
        number("0.5", m.snapshot().variables[VariableId("A")]!!)
        number("-30", m.snapshot().variables[VariableId("B")]!!); number("-45", m.snapshot().variables[VariableId("C")]!!)
        number("3", m.snapshot().variables[VariableId("D")]!!)
    }
    @Test fun domainsPoleGuardsAndHostBoundsPreserveAssignmentAndAngle() {
        for ((expression,code) in listOf("TAN90" to "TAN_DOMAIN", "ASN1.1" to "INVERSE_TRIG_DOMAIN", "ACS-1.1" to "INVERSE_TRIG_DOMAIN",
            "SIN1E14" to "MATH_RESOURCE_LIMIT", "ATN1E13" to "MATH_RESOURCE_LIMIT", "SIN1E-25" to "MATH_RESOURCE_LIMIT",
            "SIN1.123456789012345678901234567" to "MATH_RESOURCE_LIMIT")) {
            val m = ExecutionMachine(program("10 A=7:A=$expression:END")); m.step()
            val failed = assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals(code,failed.diagnostic.code,expression); number("7",m.snapshot().variables[VariableId("A")]!!)
            assertEquals(AngleUnit.DEG,m.snapshot().angleUnit)
        }
        val pole = ExecutionMachine(program("10 MODE5:A=7:A=TAN1.5707963267948966192313217:END"))
        pole.step();pole.step(); val failed=assertIs<ExecutionEffect.Failed>(pole.step())
        assertEquals("TAN_POLE_GUARD",failed.diagnostic.code)
        assertEquals("TAN",pole.program.source.slice(failed.diagnostic.span!!));number("7",pole.snapshot().variables[VariableId("A")]!!)
    }
    @Test fun exactQuadrantsAndSmallNumbersAreNotAccidentallyRoundedAcrossBoundaries() {
        val down=EvaluationArithmetic(ArithmeticPolicy(12,DecimalRounding.TOWARD_ZERO))
        number("0.999999999999",down.function(NumericFunction.COS,n("1E-24"),AngleUnit.RAD))
        number("9.99999999999E-25",down.function(NumericFunction.SIN,n("1E-24"),AngleUnit.RAD))
        number("0.5",down.function(NumericFunction.SIN,n("30"),AngleUnit.DEG))
        number("0",down.function(NumericFunction.COS,n("100"),AngleUnit.GRAD))
    }
}
