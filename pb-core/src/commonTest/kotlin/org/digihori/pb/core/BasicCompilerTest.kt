package org.digihori.pb.core

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import kotlin.test.*

class BasicCompilerTest {
    private fun document(text: String) = SourceDocument(SourceId("compiler-test"), SourceRevision(4), text)
    private fun execute(text: String, input: String? = null): ExecutionMachine {
        val compiled = BasicCompiler.compile(document(text))
        assertTrue(compiled.diagnostics.isEmpty(), compiled.diagnostics.toString())
        val m = ExecutionMachine(compiled.program!!)
        var steps = 0
        while (!m.snapshot().finished) {
            assertTrue(++steps < 100)
            if (m.snapshot().input != null) assertTrue(m.acceptInput(DecimalValue.parse(input!!)!!))
            else m.step()
        }
        return m
    }
    private fun number(expected: String, actual: DecimalValue?) {
        assertNotNull(actual)
        assertEquals(0, BigDecimal.parseString(expected).compareTo(BigDecimal.parseString(actual.text)))
    }
    @Test fun readUsesDataInLineOrderAndRestoreRewindsInBothV2Modes() {
        val source = document("""
            90 DATA REM,,"  X,Y:Z  ",7
            10 READ A,B$,C,D$,E$,$,G
            20 RESTORE:READ H,I$
            30 RESTORE 90:READ J$
            40 END
            80 DATA -12.5,ENDCAP,1E2
        """.trimIndent())
        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            val result = BasicCompiler.compile(source, mode = mode)
            val machine = ExecutionMachine(assertNotNull(result.program, result.diagnostics.toString()))
            while (!machine.snapshot().finished) machine.step()
            val snapshot = machine.snapshot()
            assertNull(snapshot.diagnostic)
            for ((name, expected) in mapOf("A" to "-12.5", "C" to "100", "G" to "7", "H" to "-12.5")) {
                number(expected, snapshot.variables[VariableId(name)])
            }
            for ((name, expected) in mapOf(
                "B\$" to "ENDCAP", "D\$" to "REM", "E\$" to "", "\$" to "  X,Y:Z  ",
                "I\$" to "ENDCAP", "J\$" to "REM",
            )) {
                assertEquals(expected, snapshot.strings[StringVariableId(name)].escaped())
            }
        }
    }

    @Test fun readDataRestoreAreRejectedByV1() {
        for (statement in listOf("READ A", "DATA 1", "RESTORE", "RESTORE 20")) {
            val source = document("10 $statement")
            val result = BasicCompiler.compile(source, mode = BasicMode.V1)
            assertNull(result.program)
            val diagnostic = result.diagnostics.single()
            val keyword = statement.substringBefore(' ')
            assertEquals("V2_${keyword}_IN_V1", diagnostic.code)
            assertEquals(keyword, source.slice(assertNotNull(diagnostic.span)))
        }
    }

    @Test fun dataErrorsPointToTheReadVariableOrRestoreTarget() {
        for ((text, code, anchor) in listOf(
            Triple("10 READ A", "OUT_OF_DATA", "A"),
            Triple("10 READ A,B:DATA 1", "OUT_OF_DATA", "B"),
            Triple("10 READ A:DATA ABC", "READ_DATA_TYPE", "A"),
            Triple("10 READ A\$:DATA ABCDEFGH", "STRING_CAPACITY", "A\$"),
            Triple("10 RESTORE 20:END", "UNDEFINED_DATA_LINE", "20"),
        )) {
            val source = document(text)
            val result = BasicCompiler.compile(source)
            val machine = ExecutionMachine(assertNotNull(result.program, result.diagnostics.toString()))
            val error = assertIs<ExecutionEffect.Failed>(machine.step()).diagnostic
            assertEquals(code, error.code)
            assertEquals(anchor, source.slice(assertNotNull(error.span)))
        }
    }

    @Test fun onBranchesToLinesAndBanksAndReturnsToTheFollowingStatement() {
        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            val source = document("""
                10 A=0:ON 2 GOSUB 1/0,120:A=A+1
                20 ON 2 GOSUB 100,#1:A=A+10
                30 ON 1 GOTO 50,#2
                40 A=400:END
                50 ON 2 GOTO 90,#2
                90 A=900:END
                100 A=100:RETURN
                120 A=A+2:RETURN
            """.trimIndent())
            val entry = assertNotNull(BasicCompiler.compile(source, mode = mode).program)
            val banks = mapOf(
                1 to BasicCompiler.compile(document("10 A=A+4:RETURN"), page = 1, mode = mode),
                2 to BasicCompiler.compile(document("10 A=A+8:END"), page = 2, mode = mode),
            )
            val machine = ExecutionMachine(entry, banks = banks)
            val visited = mutableListOf<Triple<Int, Int, Int>>()
            repeat(20) {
                val next = machine.snapshot().next ?: return@repeat
                visited += Triple(assertNotNull(next.page), assertNotNull(next.lineNumber), next.ordinalInLine)
                assertFalse(machine.step() is ExecutionEffect.Failed)
            }
            val result = machine.snapshot()
            assertTrue(result.finished)
            assertTrue(result.subroutines.entries().isEmpty())
            number("25", result.variables[VariableId("A")])
            assertEquals(listOf(
                Triple(0, 10, 0), Triple(0, 10, 1), Triple(0, 120, 0), Triple(0, 120, 1),
                Triple(0, 10, 2), Triple(0, 20, 0), Triple(1, 10, 0), Triple(1, 10, 1),
                Triple(0, 20, 1), Triple(0, 30, 0), Triple(0, 50, 0), Triple(2, 10, 0), Triple(2, 10, 1),
            ), visited)
        }
    }

    @Test fun onFallsThroughOutsideTheTargetListAndTruncatesTheSelector() {
        val machine = execute("10 ON 0 GOTO 1/0:ON -1 GOSUB 1/0:ON 3 GOTO 1/0,2/0:ON 1.9 GOTO 30:END\n30 A=7:END")
        assertNull(machine.snapshot().diagnostic)
        number("7", machine.snapshot().variables[VariableId("A")])
        for (text in listOf("ON 1", "ON 1 GOTO", "ON 1 GOTO 20,", "ON 1 GOSUB ,20")) {
            assertNull(BasicCompiler.compile(document("10 $text")).program, text)
        }
    }

    @Test fun beepProducesTheRequestedToneAndV1RejectsTheV2Statements() {
        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            val program = assertNotNull(BasicCompiler.compile(document("10 IF 1 THEN BEEP 0:BEEP 1:END"), mode = mode).program)
            val machine = ExecutionMachine(program)
            assertEquals(ExecutionEffect.Advanced, machine.step())
            assertEquals(1_200, assertIs<ExecutionEffect.Beep>(machine.step()).tone.frequencyHz)
            assertEquals(2_400, assertIs<ExecutionEffect.Beep>(machine.step()).tone.frequencyHz)
            assertEquals(ExecutionEffect.Finished, machine.step())
        }
        for (value in listOf("2", "0.5", "-1")) {
            val invalid = execute("10 BEEP $value:END")
            assertEquals("BEEP_ARGUMENT", invalid.snapshot().diagnostic?.code)
        }
        for ((statement, code) in listOf(
            "ON 1 GOTO 20" to "V2_ON_IN_V1",
            "ON 1 GOSUB #1" to "V2_ON_IN_V1",
            "BEEP 0" to "V2_BEEP_IN_V1",
            "BEEP 1" to "V2_BEEP_IN_V1",
        )) {
            val rejected = BasicCompiler.compile(document("10 $statement"), mode = BasicMode.V1)
            assertNull(rejected.program)
            assertEquals(code, rejected.diagnostics.single().code)
        }
    }

    @Test fun v2FunctionsAndLetRunInExtendedAndV2Modes() {
        val source = document("""
            10 LETA=1:LET $="ABCD"
            20 IF A=1 THEN LET B$=MID$(2,2)
            30 LET C$=STR$(A+2):LET D$=KEY$:LET E$=MID(2,2):LET F$=STR$(1)
            40 END
        """.trimIndent())
        val keys = KeySnapshot(listOf(KeyHold("host:K", PbKeyId("K"))))

        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            val compiled = if (mode == BasicMode.Extended) BasicCompiler.compile(source)
            else BasicCompiler.compile(source, mode = mode)
            val program = assertNotNull(compiled.program, compiled.diagnostics.toString())
            val machine = ExecutionMachine(program, initialKeys = keys)
            repeat(program.size) { machine.step() }
            val snapshot = machine.snapshot()

            assertTrue(snapshot.finished)
            assertNull(snapshot.diagnostic)
            number("1", snapshot.variables[VariableId("A")])
            for ((name, expected) in mapOf("B\$" to "BC", "C\$" to "3.0", "D\$" to "K", "E\$" to "BC", "F\$" to "1")) {
                assertEquals(expected, snapshot.strings[StringVariableId(name)].escaped(), "$mode $name")
            }
        }
    }

    @Test fun v1RejectsV2SpellingsAndKeepsTheV1Forms() {
        for ((statement, keyword) in listOf(
            "A\$=STR\$(1)" to "STR\$",
            "A\$=MID\$(1)" to "MID\$",
            "A\$=KEY\$" to "KEY\$",
            "LET A=1" to "LET",
        )) {
            val source = document("10 $statement")
            val rejected = BasicCompiler.compile(source, mode = BasicMode.V1)
            assertNull(rejected.program)
            val diagnostic = rejected.diagnostics.single()
            assertEquals(if (keyword == "LET") "V2_LET_IN_V1" else "V2_FUNCTION_IN_V1", diagnostic.code)
            assertEquals(keyword, source.slice(assertNotNull(diagnostic.span)))
        }

        val source = document("""10 A=2:$="ABCD":B$=MID(2,2):C$=KEY:END""")
        val program = assertNotNull(BasicCompiler.compile(source, mode = BasicMode.V1).program)
        val machine = ExecutionMachine(program, initialKeys = KeySnapshot(listOf(KeyHold("host:K", PbKeyId("K")))))
        repeat(program.size) { machine.step() }
        val snapshot = machine.snapshot()
        assertNull(snapshot.diagnostic)
        number("2", snapshot.variables[VariableId("A")])
        assertEquals("BC", snapshot.strings[StringVariableId("B\$")].escaped())
        assertEquals("K", snapshot.strings[StringVariableId("C\$")].escaped())
    }

    @Test fun letRequiresAssignmentAndReusesIndexedAssignment() {
        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            for (text in listOf("LET", "LET PRINT 1", "LET 1=2")) {
                val result = BasicCompiler.compile(document("10 $text"), mode = mode)
                assertEquals("LET_ASSIGNMENT_REQUIRED", result.diagnostics.single().code)
            }
            for (prefix in listOf("", "LET ")) {
                val result = BasicCompiler.compile(document("10 IF 1 THEN ${prefix}A(1)=2"), mode = mode)
                val program = assertNotNull(result.program, result.diagnostics.toString())
                assertIs<Instruction.AssignExpression>(program[1].instruction).also { assertNotNull(it.offset) }
            }
        }
    }

    @Test fun remarkIsOnlyAllowedAtTheStartOfANumberedV2Line() {
        val text = "10 GOTO 20\n20 REM  PRINT \"unclosed :  \n30 PRINT 7\n40 END"
        for (mode in listOf(BasicMode.Extended, BasicMode.V2)) {
            val program = assertNotNull(BasicCompiler.compile(document(text), mode = mode).program)
            val remark = program[1]
            assertEquals(Instruction.Remark, remark.instruction)
            assertEquals("REM  PRINT \"unclosed :  ", program.source.slice(remark.location.span))

            val machine = ExecutionMachine(program)
            assertEquals(ExecutionEffect.Advanced, machine.step())
            assertEquals(20, machine.snapshot().next?.lineNumber)
            assertEquals(ExecutionEffect.Advanced, machine.step())
            assertIs<ExecutionEffect.Output>(machine.step())
        }
        val v1 = BasicCompiler.compile(document("10 REM comment"), mode = BasicMode.V1)
        assertEquals("V2_REM_IN_V1", v1.diagnostics.single().code)
        for (body in listOf("PRINT 1:REM unmatched\"", "IF 1 THEN REM comment", "IF 1;REM comment")) {
            val result = BasicCompiler.compile(document("10 $body"), mode = BasicMode.V2)
            assertEquals("REM_LINE_START_REQUIRED", result.diagnostics.single().code)
        }
        assertNotNull(BasicCompiler.compile(document("10 PRINT \"REM: DATA\"")).program)
    }

    @Test fun v1ThenAcceptsLineAndBankTargetsAndKeepsSemicolonStatements() {
        for (source in listOf("10 IF 1 THEN 20\n20 END", "10 IF 1 THEN #2", "10 IF 1;PRINT 7")) {
            val document = SourceDocument(SourceId("test"), SourceRevision(1), source)
            val result = BasicCompiler.compile(document, mode = BasicMode.V1)
            assertEquals(emptyList(), result.diagnostics, source)
            val program = checkNotNull(result.program)
            assertEquals(BasicMode.V1, program.withInitialVariables(emptyList()).basicMode)
        }
    }

    @Test fun realSourceExecutesAssignmentArithmeticInputAndPrint() {
        val m = execute("10 A=0.1+0.2\r\n20 INPUTB\r\n30 C=(A+B)*2:PRINT C\r\n40 END\r\n", "2")
        number("0.3", m.snapshot().variables[VariableId("A")])
        number("4.6", m.snapshot().variables[VariableId("C")])
        assertEquals(26, m.snapshot().variables.size)
    }
    @Test fun sourceOrderAndUtf16SpansRemainOriginal() {
        val d = document("\uFEFF20 PRINT\"<>:\\NE\":PRINT(1+2)*3\r\n10 A=1\r\n")
        val p = BasicCompiler.compile(d).program!!
        assertEquals(listOf(10, 20, 20), p.locations().entries().map { it.lineNumber })
        assertEquals(listOf("A=1", "PRINT\"<>:\\NE\"", "PRINT(1+2)*3"), p.locations().entries().map { d.slice(it.span) })
        assertEquals(listOf(0, 0, 1), p.locations().entries().map { it.ordinalInLine })
        assertEquals(d.text, p.source.text)
    }
    @Test fun quotedAliasesAndEscapesProduceLogicalCells() {
        for (symbol in PbSymbol.entries) {
            val p = BasicCompiler.compile(document("10 PRINT\"${symbol.escape}\"")).program!!
            val output = assertIs<ExecutionEffect.Output>(ExecutionMachine(p).step()).text
            assertEquals(1, output.length)
            assertEquals(PbCharacter.Special(symbol), output[0])
        }
        val p = BasicCompiler.compile(document("10 PRINT\"<>:^\\\\\"")).program!!
        val output = assertIs<ExecutionEffect.Output>(ExecutionMachine(p).step()).text
        assertEquals(5, output.length)
        assertEquals(PbCharacter.Text('<'), output[0])
        assertEquals(PbCharacter.Text(':'), output[2])
        assertEquals(PbCharacter.Special(PbSymbol.UP_ARROW), output[3])
        assertEquals(PbCharacter.Text('\\'), output[4])
    }
    @Test fun precedenceSignsAndIndependentDecimalReferences() {
        for ((expression, expected) in listOf("2+3*4" to "14", "(2+3)*4" to "20", "-2*-3+1" to "7", "0.1+0.2" to "0.3", "2/3" to "0.666666666667", "1/3" to "0.333333333333", "100-4/2-3" to "95", "1\\EX2+1\\EM2" to "100.01")) {
            val d = document(expression)
            val compiled = BasicExpressions.compile(d)
            assertTrue(compiled.diagnostics.isEmpty(), expression)
            number(expected, ExpressionEvaluator().evaluate(compiled.expression!!, VariableSnapshot(emptyList())))
        }
    }
    @Test fun syntaxFailureNeverReturnsPartialProgram() {
        for (text in listOf("PRINT1", "10 A=1\n10 END", "0 END", "10000 END", "10 A=1:\n20 END", "10 INPUTAB", "10 PRINT\"bad", "10 PRINT\"\\ZZ\"", "10 PRINT\"あ\"", "10 A=2%3", "10 A=RND1", "10 A=(1+)", "10 A=1B", "10 END:READ1")) {
            val result = BasicCompiler.compile(document(text))
            assertNull(result.program, text); assertTrue(result.diagnostics.isNotEmpty(), text)
            result.diagnostics.forEach { it.span?.let { span -> assertEquals(SourceRevision(4), span.revision) } }
        }
    }
    @Test fun zeroDivisionHasOperatorSpanAndDoesNotCommitAssignment() {
        val d = document("10 A=7\n20 A=1/(2-2)\n30 END")
        val m = ExecutionMachine(BasicCompiler.compile(d).program!!)
        m.step()
        val fault = assertIs<ExecutionEffect.Failed>(m.step()).diagnostic
        assertEquals("DIVISION_BY_ZERO", fault.code)
        assertEquals("/", d.slice(fault.span!!))
        number("7", m.snapshot().variables[VariableId("A")])
    }
    @Test fun resourceLimitsAreSeparateFromPbStackOrNumericLimits() {
        val chain = "10 A=" + List(300) { "1" }.joinToString("+")
        assertEquals("EXPRESSION_RESOURCE_LIMIT", BasicCompiler.compile(document(chain)).diagnostics.first().code)
        val deep = "10 A=" + "(".repeat(40) + "1" + ")".repeat(40)
        assertEquals("EXPRESSION_RESOURCE_LIMIT", BasicCompiler.compile(document(deep)).diagnostics.first().code)
        val p = BasicCompiler.compile(document("10 A=1E1001")).program!!
        val diagnostic = assertIs<ExecutionEffect.Failed>(ExecutionMachine(p).step()).diagnostic
        assertEquals("NUMERIC_RESOURCE_LIMIT", diagnostic.code)
        assertEquals("evaluation-12-half-up-per-operation", EvaluationArithmetic().policyId)
        number("0", execute("10 A=Z+0\n20 END").snapshot().variables[VariableId("A")])
    }
}
