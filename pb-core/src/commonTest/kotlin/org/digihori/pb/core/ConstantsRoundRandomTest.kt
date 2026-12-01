package org.digihori.pb.core

import kotlin.test.*

class ConstantsRoundRandomTest {
    private fun n(text:String)=DecimalValue.parse(text)!!
    private fun number(expected:String,actual:DecimalValue)=assertEquals(0,EvaluationArithmetic().compare(n(expected),actual),"Expected $expected actual ${actual.text}")
    private fun program(text:String):CompiledProgram {
        val parsed=BasicCompiler.compile(SourceDocument(SourceId("random-round"),SourceRevision(15),text))
        assertTrue(parsed.diagnostics.isEmpty(),parsed.diagnostics.toString());return parsed.program!!
    }
    private fun value(text:String):DecimalValue {
        val parsed=BasicExpressions.compile(SourceDocument(SourceId("expression"),SourceRevision(1),text))
        assertTrue(parsed.diagnostics.isEmpty(),"$text: ${parsed.diagnostics}")
        return ExpressionEvaluator().evaluate(parsed.expression!!,VariableSnapshot(emptyList()))
    }
    @Test fun piAliasesRetainOriginalSpansAndTextRemainsDistinct() {
        for(alias in listOf("PI","π","\\PI")) {
            number("3.14159265359",value(alias))
            val p=program("10 A=$alias:PRINT\"\\PI\":END")
            assertEquals("A=$alias",p.source.slice(p[0].location.span))
            val m=ExecutionMachine(p);m.step();val text=assertIs<ExecutionEffect.Output>(m.step())
            assertEquals(PbCharacter.Special(PbSymbol.PI),text.text[0]);assertNull(text.number)
        }
        assertEquals(3,piReferences.size)
        for(row in piReferences) number(row.expected,EvaluationArithmetic(ArithmeticPolicy(12,row.rounding)).constant(NumericConstant.PI))
        // No Euler constant is introduced; E remains an ordinary variable.
        val m=ExecutionMachine(program("10 E=7:A=PI:E=E+1:END"));while(!m.snapshot().finished)m.step()
        number("8",m.snapshot().variables[VariableId("E")]!!)
    }
    @Test fun rndMatchesIndependentQuantizeReferencesAndIgnoresResearchRoundingSwitch() {
        assertEquals(117,roundReferences.size)
        for(row in roundReferences)for(mode in DecimalRounding.entries) {
            val arithmetic=EvaluationArithmetic(ArithmeticPolicy(12,mode))
            number(row.expected,arithmetic.round(n(row.value),n(row.position)))
        }
    }
    @Test fun rndFormsArgumentBoundariesAndOmittedCloseAreExplicit() {
        for((expression,expected) in listOf("RND(12.25,-2)" to "12.3","RND-12.25,-2" to "-12.3","RND(1+2,-1)" to "3",
            "RND(1+2),-1" to "3","RND(1+RND2.5,-1),-2" to "4","RND1.25,-2+1" to "2.3","RND(1.25,(-2+1))" to "1",
            "RND(RND(12.345,-3),-2)" to "12.4","RND(PI,-3" to "3.14")) number(expected,value(expression))
        for(text in listOf("RND1","RND(1)","RND(1,,2)","RND(1,)","RND(1,-2+1)","RAN#()","PI()","1,2")) {
            assertNull(BasicExpressions.compile(SourceDocument(SourceId("invalid"),SourceRevision(0),text)).expression,text)
        }
    }
    @Test fun rndInvalidPositionDoesNotCommitAssignmentAndPointsToPosition() {
        for(position in listOf("100","-100","1E99")) {
            val p=program("10 A=7:A=RND(1.25,$position):END")
            val m=ExecutionMachine(p);m.step();val failed=assertIs<ExecutionEffect.Failed>(m.step())
            assertEquals("RND_POSITION_RANGE",failed.diagnostic.code);assertEquals(position,p.source.slice(failed.diagnostic.span!!))
            number("7",m.snapshot().variables[VariableId("A")]!!)
        }
    }
    @Test fun randomGeneratorMatchesIndependentUnboundedIntegerReferences() {
        assertEquals(48,randomReferences.size)
        for(seed in randomReferences.map{it.seed}.distinct()) {
            val sequence=RandomSequence(RandomState(seed))
            for(row in randomReferences.filter{it.seed==seed}) {
                assertEquals(row.expected,sequence.next().text)
                assertEquals(RandomState(row.seed,row.state,row.draws),sequence.snapshot())
            }
        }
        assertFailsWith<IllegalArgumentException>{RandomState(0)}
        assertFailsWith<IllegalArgumentException>{RandomState(Int.MAX_VALUE)}
    }
    @Test fun randomEvaluationOrderIsLeftToRightAndSkippedBranchesDoNotDraw() {
        val m=ExecutionMachine(program("10 IF0THENA=RAN#\n20 A=RAN#:B=RAN#-RAN#:END"),initialRandom=RandomState(42))
        val sequence=RandomSequence(RandomState(42));val first=sequence.next();val left=sequence.next();val right=sequence.next()
        m.step();assertEquals(0,m.snapshot().random.draws)
        while(!m.snapshot().finished)m.step()
        number(first.text,m.snapshot().variables[VariableId("A")]!!)
        number(EvaluationArithmetic().calculate(ArithmeticOperator.SUBTRACT,left,right).text,m.snapshot().variables[VariableId("B")]!!)
        assertEquals(sequence.snapshot(),m.snapshot().random)
    }
    @Test fun randomDrawsBeforeFailureAreRetainedWhileAssignmentIsNotCommitted() {
        val p=program("10 A=7:A=RAN#/0:END");val m=ExecutionMachine(p,initialRandom=RandomState(1));m.step()
        val failed=assertIs<ExecutionEffect.Failed>(m.step());assertEquals("DIVISION_BY_ZERO",failed.diagnostic.code)
        number("7",m.snapshot().variables[VariableId("A")]!!);assertEquals(1,m.snapshot().random.draws)
        val noContext=BasicExpressions.compile(SourceDocument(SourceId("context"),SourceRevision(0),"RAN#")).expression!!
        val error=assertFailsWith<EvaluationFailure>{ExpressionEvaluator().evaluate(noContext,VariableSnapshot(emptyList()))}
        assertEquals("RANDOM_CONTEXT_REQUIRED",error.diagnostic.code)
    }
    @Test fun queryingSnapshotsDoesNotAdvanceRandomAndFreshMachineCanReplay() {
        val p=program("10 A=RAN#:B=RND(RAN#,-4):END");val m=ExecutionMachine(p,initialRandom=RandomState(123456789))
        repeat(10){m.snapshot()};assertEquals(0,m.snapshot().random.draws)
        m.step();val saved=m.snapshot();repeat(5){m.snapshot()};assertEquals(saved.random,m.snapshot().random)
        while(!m.snapshot().finished)m.step()
        val replay=ExecutionMachine(p,initialRandom=RandomState(123456789));while(!replay.snapshot().finished)replay.step()
        assertEquals(m.snapshot().variables.entries(),replay.snapshot().variables.entries())
        assertEquals(1,saved.random.draws);assertEquals(2,m.snapshot().random.draws)
        assertEquals(0,RandomSequence(RandomState(1)).snapshot().draws)
    }
}
