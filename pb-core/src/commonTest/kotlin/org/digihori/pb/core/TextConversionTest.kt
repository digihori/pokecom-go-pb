package org.digihori.pb.core

import kotlin.test.*

class TextConversionTest {
    private fun n(text:String)=DecimalValue.parse(text)!!
    private fun cells(text:String)=assertIs<PbTextDecoding.Value>(PbTextCodec.decodeEscaped(text)).text
    private fun compile(source:String):CompiledProgram {
        val result=BasicCompiler.compile(SourceDocument(SourceId("conversion"),SourceRevision(8),source))
        assertTrue(result.diagnostics.isEmpty(),"$source: ${result.diagnostics}");return result.program!!
    }
    private fun run(source:String):ExecutionMachine {
        val m=ExecutionMachine(compile(source));var count=0
        while(!m.snapshot().finished){assertTrue(++count<100);assertFalse(m.step() is ExecutionEffect.Failed,m.snapshot().diagnostic.toString())}
        return m
    }
    @Test fun completeDecimalInputsMatchIndependentJavaDecimalReferences() {
        assertEquals(66,textConversionReferences.size)
        for (row in textConversionReferences.filter { it.whole != null }) {
            assertEquals(0, EvaluationArithmetic().compare(n(row.whole!!), BasicTextConversions.value(cells(row.input))), row.input)
        }
    }
    @Test fun strTextLayoutMatchesIndependentJavaScaleAndExponentReferences() {
        for(row in textConversionReferences.filter{it.whole!=null})
            assertEquals(row.whole,BasicTextConversions.string(n(row.input)).escaped(),row.input)
    }
    @Test fun valConvertsSignedDecimalAndUsesNumericPrefix() {
        for(text in listOf("12.34","+12.34","-12.34",".5","-.5","1E3","-1E3")){
            val m=run("10 $=\"$text\":A=VAL($):END")
            assertEquals(0,EvaluationArithmetic().compare(n(text),m.snapshot().variables[VariableId("A")]!!))
        }
        for ((text, expected) in mapOf(
            "12PB" to "12", "-12PB" to "-12", "12 " to "12", "1.2.3" to "1.2",
            "12\\HT" to "12", "12\\EX3" to "12E+3", "12E3ABC" to "12E3",
        )) {
            assertEquals(expected, BasicTextConversions.value(cells(text)).text, text)
        }
        val signed = run("10 A$=\"-1.2ABC\":B=VAL(A$):END")
        assertEquals("-1.2", signed.snapshot().variables[VariableId("B")]!!.text)
        for ((text, expected) in mapOf(
            "12ABC" to "12",
            "-1.23ABC" to "-1.23",
            "1\\EX5ABC" to "100000",
            "1\\EM2ABC" to "0.01",
        )) {
            val machine = run("10 $=\"$text\":B=VAL($):END")
            assertEquals(0, EvaluationArithmetic().compare(n(expected), machine.snapshot().variables[VariableId("B")]!!), text)
        }
        for (text in listOf(" 12", "", "ABC12", "+ABC"))
            assertEquals("VAL_FORMAT",assertFailsWith<NumericFailure>{BasicTextConversions.value(cells(text))}.code,text)
    }
    @Test fun valReadsVariablesAndVariableLeadingConcatenationWithoutClearingSource() {
        val m=run("10 A$=\"12\":$=\".34\":B=VAL(A$+$):C$=\"-12.34\":C=VAL(C$):END")
        assertEquals("12.34",m.snapshot().variables[VariableId("B")]!!.text)
        assertEquals("-12.34",m.snapshot().variables[VariableId("C")]!!.text)
        assertEquals("12",m.snapshot().strings[StringVariableId("A$")].escaped())
    }
    @Test fun strUsesRetainedScaleAndOrdinaryExponentCharactersNotLcdFormatting() {
        val m=run("10 A$=STR$(1.2500):$=STR$(1E-7):B=VAL($):C$=STR$(VAL(A$)):END")
        assertEquals("1.2500",m.snapshot().strings[StringVariableId("A$")].escaped())
        assertEquals("1E-7",m.snapshot().strings[StringVariableId("$")].escaped())
        assertEquals(PbCharacter.Text('E'),m.snapshot().strings[StringVariableId("$")][1])
        assertEquals("1.2500",m.snapshot().strings[StringVariableId("C$")].escaped())
        assertEquals(0,EvaluationArithmetic().compare(n("1E-7"),m.snapshot().variables[VariableId("B")]!!))
    }
    @Test fun signedValueViaVariableAndSignedOperationAfterFirstAtomAreAccepted() {
        val m=run("10 A=-1:A$=STR$(A):B$=STR$(0-1):C$=STR$(ABS(-1)):END")
        assertEquals("-1",m.snapshot().strings[StringVariableId("A$")].escaped())
        assertEquals(0,EvaluationArithmetic().compare(n("-1"),BasicTextConversions.value(m.snapshot().strings[StringVariableId("B$")])) )
        assertEquals(0,EvaluationArithmetic().compare(n("1"),BasicTextConversions.value(m.snapshot().strings[StringVariableId("C$")])))
    }
    @Test fun strOmittedClosingAndSourceSpansArePreserved() {
        val source="10 A$=STR$(1.2500:$=STR$(1E3\r\n20 END\r\n"
        val p=compile(source);assertTrue(assertIs<StringExpression.Str>(assertIs<Instruction.AssignString>(p[0].instruction).expression).closingOmitted)
        assertEquals("A$=STR$(1.2500",p.source.slice(p[0].location.span))
        val m=run(source);assertEquals(source,m.program.source.text);assertEquals("1E+3",m.snapshot().strings[StringVariableId("$")].escaped())
    }
    @Test fun conversionFailuresKeepSharedRegionsAndAnchorFunctionOrInnerOperator() {
        for((statement,code,anchor) in listOf(Triple("A=VAL(A$)","VAL_FORMAT","VAL"),Triple("A$=STR$(1/0)","DIVISION_BY_ZERO","/"))){
            val p=compile("10 A$=\"KEEP\":$statement:END");val m=ExecutionMachine(p);m.step();val saved=m.snapshot()
            val failed=assertIs<ExecutionEffect.Failed>(m.step());assertEquals(code,failed.diagnostic.code)
            assertEquals(anchor,p.source.slice(failed.diagnostic.span!!));assertEquals("KEEP",m.snapshot().strings[StringVariableId("A$")].escaped())
            assertEquals("KEEP",saved.strings[StringVariableId("A$")].escaped())
        }
        val p=compile("10 A=7:A$=STR$(12345678):END");val m=ExecutionMachine(p);m.step()
        assertEquals("STRING_CAPACITY",assertIs<ExecutionEffect.Failed>(m.step()).diagnostic.code);assertEquals("7",m.snapshot().variables[VariableId("A")]!!.text)
    }
    @Test fun parseAndFormattingHostBoundsAreCheckedIndependentlyOfPbMemory() {
        assertEquals("NUMERIC_RESOURCE_LIMIT",assertFailsWith<NumericFailure>{BasicTextConversions.value(cells("1".repeat(301)))}.code)
        assertEquals("NUMERIC_RESOURCE_LIMIT",assertFailsWith<NumericFailure>{BasicTextConversions.value(cells("1E1001"))}.code)
        assertEquals("NUMERIC_RESOURCE_LIMIT",assertFailsWith<NumericFailure>{BasicTextConversions.string(n("1E1001"))}.code)
        assertEquals("NUMERIC_RESOURCE_LIMIT",assertFailsWith<NumericFailure>{BasicTextConversions.string(n("0E-2147483648"))}.code)
    }
    @Test fun strSupportsConcatenationMidAndComparisonWithoutLosingEvaluationContext() {
        val m=run("10 MODE5:A$=STR$(INT(ATN1)):$=\"1\"+STR$(2):B=VAL($):C=STR$(1)=\"1\":$=STR$(RAN#):END")
        assertEquals(0,EvaluationArithmetic().compare(n("0"),BasicTextConversions.value(m.snapshot().strings[StringVariableId("A$")])))
        assertEquals("12",m.snapshot().variables[VariableId("B")]!!.text)
        assertEquals("1",m.snapshot().variables[VariableId("C")]!!.text);assertEquals(1L,m.snapshot().random.draws)
    }
    @Test fun legacyArgumentEntrancesRemainRestrictedWhileValConversionChanges() {
        for(text in listOf("A=VAL(\"1\")","A=VAL(\"1\"","A=VAL\"1\"","A=VAL(\"1\"+A$)","A=VAL(STR$(1))","A=VAL(1)","A$=STR$(-1)","A$=STR$(+1)","A$=STR$((1))","A$=STR$()","A$=STR$(\"1\")","A$=STR(1)","A$=STR$(1,2)")){
            assertNull(BasicCompiler.compile(SourceDocument(SourceId("bad"),SourceRevision(1),"10 $text:END")).program,text)
        }
    }
}
