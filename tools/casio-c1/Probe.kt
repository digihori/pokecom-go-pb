import org.digihori.pb.core.PbCassetteModel
import org.digihori.pb.session.*

fun probe(bytes: ByteArray, v2: Boolean): String {
    val model = if (v2) PbCassetteModel.PB110 else PbCassetteModel.PB100
    val audio = PbWav.read(bytes)
    val results = audio.channels.indices.map { PbWav.analyze(audio, it, model) }
    val program = PbWav.decodeProgram(bytes, model = model)
    check(program == results.firstNotNullOf { it.program })
    val all = program.format == "SAVE A"
    check(program.banks.keys == (if (all) (0..9).toSet() else setOf(0)))
    val source = if (all) ProgramBankFile.encode(program.banks) else program.banks.getValue(0)
    check(ProgramBankFile.replacementsForOpen(source, 0) == program.banks)
    return buildString {
        appendLine("${program.format}|${program.name}|${audio.sampleRate}|${audio.bitDepth}|${audio.channels.size}|${audio.channels.first().size}")
        for (r in results) {
            appendLine("${r.channel} ${r.segments.map { it.size }} ${r.issues} ${r.program == program}")
            appendLine(r.frames.joinToString())
        }
        append("===BASIC===\n")
        append(source)
    }
}
