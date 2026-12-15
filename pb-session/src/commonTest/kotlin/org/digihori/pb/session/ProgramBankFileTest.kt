package org.digihori.pb.session

import kotlin.test.Test
import kotlin.test.assertEquals

class ProgramBankFileTest {
    @Test fun openUsesTheSelectedBankUnlessTheFileHasAHeading() {
        assertEquals(mapOf(5 to "10 END"), ProgramBankFile.replacementsForOpen("10 END", 5))
        assertEquals(mapOf(5 to ""), ProgramBankFile.replacementsForOpen("", 5))
        assertEquals((0..9).associateWith { if (it == 3) "30 END" else "" },
            ProgramBankFile.replacementsForOpen("[P3]\n30 END", 5))
    }

    @Test fun saveSingleBankWritesOnlyItsContentsWithoutAHeading() {
        val banks = List(10) { if (it == 5) "50 END" else "" }
        assertEquals("50 END\n", ProgramBankFile.encodeSelection(banks, 5))
        assertEquals("", ProgramBankFile.encodeSelection(banks, 3))
        assertEquals(banks, ProgramBankFile.decode(ProgramBankFile.encodeSelection(banks, null)).values.toList())
    }
}
