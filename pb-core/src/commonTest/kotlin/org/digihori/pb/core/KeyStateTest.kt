package org.digihori.pb.core

import kotlin.test.*

class KeyStateTest {
    private fun compile(text:String):CompiledProgram {
        val p=BasicCompiler.compile(SourceDocument(SourceId("keys"),SourceRevision(1),text));assertTrue(p.diagnostics.isEmpty(),p.diagnostics.toString());return p.program!!
    }
    @Test fun sourcesHoldIndependentlyAndLegacyPriorityOverridesArrivalOrder() {
        val k=KeyMatrix();assertEquals(KeyChange.CHANGED,k.press("keyboard:A",PbKeyId("A")))
        k.press("pad:1",PbKeyId("A"));k.release("keyboard:A");assertEquals(65,k.snapshot().reading!!.numericCode)
        k.press("keyboard:4",PbKeyId("4"));assertEquals(PbKeyId("A"),k.snapshot().reading!!.key)
        k.press("keyboard:down",PbKeyId("DA"));assertEquals(18,k.snapshot().reading!!.numericCode)
        k.release("keyboard:down");k.release("pad:1");assertEquals(52,k.snapshot().reading!!.numericCode)
    }
    @Test fun repeatsInvalidOwnersAndConflictingOwnerDoNotChangeState() {
        val k=KeyMatrix();k.press("host:1",PbKeyId("A"));val saved=k.snapshot()
        assertEquals(KeyChange.UNCHANGED,k.press("host:1",PbKeyId("A")))
        assertEquals(KeyChange.INVALID,k.press("host:1",PbKeyId("B")))
        assertEquals(KeyChange.INVALID,k.press("",PbKeyId("A")))
        assertEquals(KeyChange.INVALID,k.press("host:2",PbKeyId("UNKNOWN")))
        assertEquals(saved.holds(),k.snapshot().holds());assertEquals(KeyChange.UNCHANGED,k.release("missing"))
        k.clear();assertEquals(PbKeyId("A"),saved.reading!!.key);assertNull(k.snapshot().reading)
    }
    @Test fun boundedOwnersAndSnapshotCopiesPreventUnboundedOrMutableInput() {
        val k=KeyMatrix();repeat(KeyMatrix.MAX_OWNERS){assertEquals(KeyChange.CHANGED,k.press("pad:$it",PbKeyId("A")))}
        assertEquals(KeyChange.LIMIT,k.press("extra",PbKeyId("B")));assertEquals(KeyChange.UNCHANGED,k.press("pad:1",PbKeyId("A")))
        val holds=mutableListOf(KeyHold("a",PbKeyId("A")));val s=KeySnapshot(holds);holds.clear();assertEquals(1,s.holds().size)
        assertFailsWith<IllegalArgumentException>{KeySnapshot(listOf(KeyHold("x",PbKeyId("UNKNOWN"))))}
    }
    @Test fun keyAndKeyDollarReadTheCurrentHoldWithoutConsumingIt() {
        val p=compile("10 A=KEY:A$=KEY$:B$=KEY:C=KEY:END");val k=KeyMatrix();k.press("host:A",PbKeyId("A"))
        val m=ExecutionMachine(p,initialKeys=k.snapshot());m.step();assertEquals("65",m.snapshot().variables[VariableId("A")]!!.text)
        m.step();m.step();assertEquals("A",m.snapshot().strings[StringVariableId("A$")].escaped());assertEquals("A",m.snapshot().strings[StringVariableId("B$")].escaped())
        val old=m.snapshot();k.clear();m.setKeys(k.snapshot());m.step();assertEquals("0",m.snapshot().variables[VariableId("C")]!!.text)
        assertEquals(PbKeyId("A"),old.keys.reading!!.key)
    }
    @Test fun noKeyIsZeroOrEmptyAndNormalExponentUsesLogicalSymbol() {
        val m=ExecutionMachine(compile("10 A=KEY:A$=KEY$:END"));m.step();m.step()
        assertEquals("0",m.snapshot().variables[VariableId("A")]!!.text);assertEquals(0,m.snapshot().strings[StringVariableId("A$")].length)
        val k=KeyMatrix();k.press("host:exp",PbKeyId("EXP"));val e=ExecutionMachine(compile("10 A=KEY:A$=KEY$:END"),initialKeys=k.snapshot());e.step()
        assertEquals("240",e.snapshot().variables[VariableId("A")]!!.text);e.step()
        assertEquals(PbCharacter.Special(PbSymbol.POSITIVE_EXPONENT),e.snapshot().strings[StringVariableId("A$")][0])
    }
    @Test fun controlKeyReturnsItsNumericCodeOrEmptyText() {
        val k=KeyMatrix();k.press("host:exe",PbKeyId("EXE"));val p=compile("10 A$=\"KEEP\":B=KEY:A$=KEY$:END")
        val m=ExecutionMachine(p,initialKeys=k.snapshot());m.step();m.step();assertEquals("27",m.snapshot().variables[VariableId("B")]!!.text)
        m.step()
        assertEquals(0, m.snapshot().strings[StringVariableId("A$")].length)
    }
    @Test fun keyEvaluationRequiresAnExplicitContextOutsideMachine() {
        val d=SourceDocument(SourceId("ctx"),SourceRevision(1),"KEY")
        assertEquals("KEY_CONTEXT_REQUIRED",assertFailsWith<EvaluationFailure>{ExpressionEvaluator().evaluate(BasicExpressions.compile(d).expression!!,VariableSnapshot(emptyList()))}.diagnostic.code)
        assertEquals("KEY_CONTEXT_REQUIRED",assertFailsWith<EvaluationFailure>{StringExpressionEvaluator().evaluate(StringExpression.Key(d.span(0,3)),StringVariableSnapshot())}.diagnostic.code)
    }
    @Test fun bareKeyUsesTheComparisonOperandsType() {
        compile("8 END\n20 PRINT CSR 0;$;CSR A;\"'\";:GOSUB #1:A=A+1:IF KEY=\"\" THEN 8")
        val comparisons = compile("10 A=KEY=\"\":B=\"\"=KEY:C=KEY=0:END")
        val machine = ExecutionMachine(comparisons)
        repeat(3) { machine.step() }
        for (name in listOf("A", "B", "C")) {
            assertEquals("1", machine.snapshot().variables[VariableId(name)]?.text)
        }
    }
    @Test fun bareKeyTreatsControlKeysWithoutTextAsEmptyInStringComparisons() {
        val keys = KeyMatrix()
        keys.press("host:exe", PbKeyId("EXE"))
        val machine = ExecutionMachine(compile("10 A=KEY=\"\":END"), initialKeys = keys.snapshot())

        machine.step()

        assertEquals("1", machine.snapshot().variables[VariableId("A")]?.text)
    }
    @Test fun keysAreArgumentlessAndStringComparisonSupportsKeyDollar() {
        for(text in listOf("A=KEY()","A$=KEY$()","A=KEY$","A=LEN(KEY$)"))assertNull(BasicCompiler.compile(SourceDocument(SourceId("bad"),SourceRevision(1),"10 $text:END")).program,text)
        val k=KeyMatrix();k.press("host:4",PbKeyId("4"));val m=ExecutionMachine(compile("10 A=KEY$=\"4\":B$=STR$(KEY):END"),initialKeys=k.snapshot())
        m.step();m.step();assertEquals("1",m.snapshot().variables[VariableId("A")]!!.text);assertEquals("52",m.snapshot().strings[StringVariableId("B$")].escaped())
    }
}
