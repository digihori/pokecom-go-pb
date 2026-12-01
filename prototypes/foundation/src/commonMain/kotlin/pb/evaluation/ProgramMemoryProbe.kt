package pb.evaluation

/** Estimates PB program occupancy using encoded body length + legacy line/DEFM accounting.
 * This is not syntax validation and not yet verified against physical PB memory readouts.
 */
data class ProbeLineMemory(val page: Int,val number: Int,val bodySteps: Int,val steps: Int,val wireBody: List<Int>)
data class ProbeMemoryReport(val lines: List<ProbeLineMemory>,val programSteps: Int,val extraMemories: Int,val variableSteps: Int,val capacity: Int) {
    val usedSteps get()=programSteps+variableSteps
    val remainingSteps get()=capacity-usedSteps
    val exceedsCapacity get()=remainingSteps<0
    val displayedRemaining get()=remainingSteps.coerceAtLeast(0)
    val totalMemories get()=26+extraMemories
}
object ProgramMemoryProbe {
    private val keywords=ProbeReservedRegistry.wireBySpelling.keys.sortedByDescending {it.length}
    private val extensions=listOf("RESTORE","MID$","STR$","KEY$","BEEP","READ","DATA","LET","REM","ON","VER")
    fun encodeBody(body: String): List<Int> {
        // Tabs are layout only outside strings. Preserve positions/characters inside strings.
        var quoted=false
        val normalized=buildString {body.forEach { c ->
            if(c=='"') quoted=!quoted
            if(c=='\t' && !quoted) append(' ') else append(c)
        }}
        val units=SymbolBoundaryProbe.scan(normalized)
        val bytes=SymbolBoundaryProbe.encode(units)
        val result=mutableListOf<Int>();var i=0;quoted=false
        while(i<units.size) {
            val unit=units[i];val char=(unit.meaning as? SymbolMeaning.Ordinary)?.char
            if(char=='"') {quoted=!quoted;result+=bytes[i++];continue}
            if(!quoted && char==' ') {i++;continue}
            if(!quoted) {
                require(char==null || char !in 'a'..'z') {"Lowercase outside strings is not supported by the capacity probe"}
                require(extensions.none {normalized.startsWith(it,unit.start)}) {"Unmapped legacy extension or disputed spelling at ${unit.start}"}
                val word=keywords.firstOrNull {normalized.startsWith(it,unit.start)}
                if(word!=null) {
                    val end=unit.start+word.length
                    result+=ProbeReservedRegistry.wireBySpelling.getValue(word)
                    while(i<units.size && units[i].end<=end) i++
                    continue
                }
            }
            result+=bytes[i++]
        }
        return result
    }
    fun measure(source: String,capacity: Int=544,extraMemories: Int=0): ProbeMemoryReport {
        require(capacity==544 || capacity==1568)
        require(extraMemories in 0..if(capacity==544) 68 else 196)
        require(source.length<=1_000_000) {"Probe input bound"}
        val lines=mutableListOf<ProbeLineMemory>();val seen=mutableSetOf<Pair<Int,Int>>()
        var page=0
        for(raw in source.split('\n')) {
            val text=raw.removeSuffix("\r");if(text.isBlank())continue
            Regex("^\\[P([0-9])]$").matchEntire(text.trim())?.let {page=it.groupValues[1].toInt();continue}
            val row=Regex("^\\s*([0-9]+)\\s*(.*)$").matchEntire(text) ?: throw IllegalArgumentException("Line number or page header required")
            val number=row.groupValues[1].toInt();require(number in 1..9999)
            require(seen.add(page to number)) {"Duplicate line; edit/delete semantics are outside this probe"}
            val body=row.groupValues[2];require(body.isNotBlank()) {"Line deletion is outside this probe"}
            val encoded=encodeBody(body)
            lines+=ProbeLineMemory(page,number,encoded.size,encoded.size+3,encoded)
        }
        return ProbeMemoryReport(lines,lines.sumOf {it.steps},extraMemories,extraMemories*8,capacity)
    }
}
