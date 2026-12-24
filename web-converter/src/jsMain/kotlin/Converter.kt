@file:OptIn(ExperimentalJsExport::class)

import org.digihori.pb.core.*
import org.digihori.pb.session.*

@JsExport
fun convert(source: String, name: String, all: Boolean, selected: Int, v2: Boolean, expanded: Boolean?): dynamic {
    require(source.length <= 65536) { "ソースが長すぎます（上限 65,536 文字）。" }
    val mode = if (v2) BasicMode.V2 else BasicMode.V1
    val normalized = source.lineSequence().joinToString("\n") { legacyLine.replaceFirst(it, "$1 ") }
    val banks = ProgramBankFile.decode(normalized).filterValues { it.isNotBlank() }
    require(banks.isNotEmpty()) { "プログラムを入力してください。" }
    val bank = selected.takeIf { it in banks } ?: banks.keys.min()
    val target = if (all) banks else mapOf(bank to banks.getValue(bank))
    val result = js("({})")
    result.banks = banks.keys.sorted().toTypedArray()
    result.bank = bank
    // Only the legacy standalone UI requests a device capacity check.
    val limit = when (expanded) {
        true -> ProgramCapacity.EXPANDED
        false -> ProgramCapacity.STANDARD
        null -> null
    }
    var steps = 0
    var lines = 0
    val errors = mutableListOf<String>()
    for ((id, text) in target) {
        val doc = SourceDocument(SourceId("P$id"), SourceRevision(1), text)
        val parsed = BasicCompiler.compile(doc, id, mode)
        for (diagnostic in parsed.diagnostics.take(5)) {
            val line = diagnostic.span?.let { text.take(it.start).substringAfterLast('\n') + text.drop(it.start).substringBefore('\n') }
            val number = line?.substringBefore(' ').orEmpty()
            errors.add("P$id $number  ${diagnostic.message}")
        }
        for (line in text.lineSequence()) {
            lines++
            val number = line.substringBefore(' ').toInt()
            val body = line.substringAfter(' ')
            steps += ProgramCapacity.lineSteps(number, body, mode)
            if (ProgramCapacity.encodeCassetteLine(number, body, mode.cassetteModel) == null && errors.size < 5) {
                errors.add("P$id $number  この機種では変換できない文字または命令があります。")
            }
        }
    }
    result.steps = steps
    result.lines = lines
    if (limit != null && steps > limit) errors.add("容量を ${steps - limit} ステップ超過しています。")
    if (!Regex("[A-Z0-9]{1,8}").matches(name)) errors.add("テープ名は半角英数字で1〜8文字です。")
    if (errors.isEmpty()) {
        val program = if (all) ProgramBankFile.encode(target) else target.getValue(bank)
        val blocks = PbCassette.encode(program, name, true, all, mode.cassetteModel)
        result.wav = PbWav.encodeSegments(blocks, mode.cassetteModel)
    }
    result.error = errors.take(5).joinToString("\n")
    return result
}

private val legacyLine = Regex("^([ \\t]*[0-9]+)[ \\t]*:")
fun main() = Unit
