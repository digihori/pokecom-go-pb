package pb.evaluation

import kotlin.test.*

class ProgramMemoryProbeTest {
    @Test fun publishedExampleAndLegacyAccounting() {
        val m=ProgramMemoryProbe.measure("10 PRINT A\n20 END")
        assertEquals(listOf(0xA6,0x20),m.lines[0].wireBody)
        assertEquals(listOf(5,4),m.lines.map {it.steps})
        assertEquals(9,m.usedSteps);assertEquals(535,m.remainingSteps)
    }
    @Test fun originalScriptAndLegacyAgreeOnRepresentativeCasesExceptRecordedDifferences() {
        val disagreements=setOf("PRINTMID(1,2)","FORI=1TO3:NEXTI","IFA\\NEBTHEN20")
        for(v in MemoryProbeVectors.cases) {
            val actual=ProgramMemoryProbe.encodeBody(v.body)
            if(v.body !in disagreements) {
                assertEquals(v.scriptWireBody,actual,v.body)
                assertEquals(v.legacyBodySteps,actual.size,v.body)
            } else assertNotEquals(v.scriptWireBody,actual,v.body)
        }
        assertEquals(listOf(0xA6,0x92,0x11,0x5D,0x12,0x1C),ProgramMemoryProbe.encodeBody("PRINTMID(1,2)"))
        assertEquals(listOf(0xA0,0x28,0x0C,0x11,0x95,0x13,0xFE,0xA1,0x28),ProgramMemoryProbe.encodeBody("FORI=1TO3:NEXTI"))
        assertEquals(listOf(0xA5,0x20,0x0F,0x21,0x97,0x12,0x10),ProgramMemoryProbe.encodeBody("IFA\\NEBTHEN20"))
    }
    @Test fun keywordsAndLiteralContextsAreCountedAsEncodedCells() {
        assertEquals(46,ProbeReservedRegistry.wireBySpelling.size)
        for((word,wire) in ProbeReservedRegistry.wireBySpelling) {
            assertEquals(listOf(wire),ProgramMemoryProbe.encodeBody(word),word)
        }
        assertEquals(ProgramMemoryProbe.encodeBody("A=LEN(\"ABC\")"),ProgramMemoryProbe.encodeBody(" A =\tLEN(\"ABC\") "))
        assertEquals(5,ProgramMemoryProbe.encodeBody("PRINT\"<>\"").size)
        assertEquals(4,ProgramMemoryProbe.encodeBody("PRINT\"\\NE\"").size)
        assertEquals(listOf(0xA6,7,0,0x67,7),ProgramMemoryProbe.encodeBody("PRINT\" \\SP\""))
        assertEquals(listOf(0xA6,7,0x5F,7,0xFE,0xAA),ProgramMemoryProbe.encodeBody("PRINT\":\":END"))
    }
    @Test fun capacityEdgesAndDefmUseSharedPoolWithoutExecutionLimit() {
        for(capacity in listOf(544,1568)) {
            // Synthetic long lines isolate accounting, not the machine's per-line acceptance.
            for(delta in listOf(-1,0,1)) {
                val m=ProgramMemoryProbe.measure("10 PRINT\"${"A".repeat(capacity-6+delta)}\"",capacity)
                assertEquals(capacity+delta,m.usedSteps)
                assertEquals(delta>0,m.exceedsCapacity)
                assertEquals(-delta,m.remainingSteps)
            }
            val max=if(capacity==544) 68 else 196
            val empty=ProgramMemoryProbe.measure("",capacity,max)
            assertEquals(capacity,empty.variableSteps);assertEquals(0,empty.remainingSteps)
            assertEquals(if(capacity==544) 94 else 222,empty.totalMemories)
            val occupied=ProgramMemoryProbe.measure("10 END",capacity,max)
            assertTrue(occupied.exceedsCapacity);assertEquals(-4,occupied.remainingSteps);assertEquals(0,occupied.displayedRemaining)
            assertFails {ProgramMemoryProbe.measure("",capacity,max+1)}
        }
        // Measurement is separate from machine execution, even when the program exceeds 544.
        val source=(1..100).joinToString("\n") {"$it A=1"}+"\n101 END"
        assertTrue(ProgramMemoryProbe.measure(source).exceedsCapacity)
        val m=BasicProbeMachine(BasicProbeProgram.parse(source));repeat(101) {m.step()};assertTrue(m.finished)
    }
    @Test fun pagesCrlfDuplicatesAndUnmappedInputAreExplicit() {
        val m=ProgramMemoryProbe.measure("[P0]\r\n10 END\r\n[P9]\r\n10 PRINTA\r\n",extraMemories=2)
        assertEquals(listOf(0,9),m.lines.map {it.page});assertEquals(9,m.programSteps);assertEquals(25,m.usedSteps)
        for(source in listOf("10 END\n10 END","[P10]\n10 END","10","0 END","10000 END","10 PRINT\"\\ZZ\"","10 BEEP","10 VER","10 a=1")) assertFails(source) {ProgramMemoryProbe.measure(source)}
    }
}
