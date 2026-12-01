package pb.evaluation.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pb.evaluation.*

@Composable
fun ProbeScreen(session: SessionProbe, openDebug: (() -> Unit)? = null,openInput: (() -> Unit)? = null) {
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("2") }
    var result by remember { mutableStateOf("") }
    fun send(command: ProbeCommand) { scope.launch { val reply = session.submit(command); result = "accepted=${reply.accepted}, revision=${reply.revision}" } }
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Pokecom GO PB — session / LCD probe", style = MaterialTheme.typography.titleLarge)
                Text("Limited BASIC probe. Not the complete PB language or final keyboard.")
                LcdProbe(state.lcdCells)
                Text("Run ${state.runId} · instruction ${state.instruction} · revision ${state.revision}")
                Text("A=${state.value} / paused=${state.paused} / foreground=${state.foreground}")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(contentPadding = PaddingValues(horizontal = 12.dp), onClick = { send(ProbeCommand.Start) }) { Text("RUN") }
                    Button(contentPadding = PaddingValues(horizontal = 12.dp), onClick = { send(ProbeCommand.Pause) }) { Text("Pause") }
                    Button(contentPadding = PaddingValues(horizontal = 12.dp), onClick = { send(ProbeCommand.Resume) }) { Text("Resume") }
                    Button(contentPadding = PaddingValues(horizontal = 12.dp), onClick = { send(ProbeCommand.Step) }) { Text("Step") }
                }
                Text("Input request: ${state.request?.id ?: "none"}")
                OutlinedTextField(input, { input = it }, label = { Text("A? (demo input)") }, singleLine = true)
                for (row in listOf("789", "456", "123", "0.-")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { key -> OutlinedButton(onClick = { input += key }) { Text(key.toString()) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { input = "" }) { Text("Clear") }
                    Button(enabled = state.request != null, onClick = {
                        state.request?.let { send(ProbeCommand.Input(it.id, input)) }
                    }) { Text("EXE") }
                    openDebug?.let { Button(onClick = it) { Text("Debug window") } }
                    openInput?.let { Button(onClick = it) { Text("Key input probe") } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { send(ProbeCommand.Speed(100)) }) { Text("100 ms") }
                    OutlinedButton(onClick = { send(ProbeCommand.Speed(10000)) }) { Text("10 s") }
                    OutlinedButton(onClick = { send(ProbeCommand.Foreground(!state.foreground)) }) { Text("Foreground toggle") }
                }
                Text(result)
            }
        }
    }
}

@Composable
fun LcdProbe(cells: List<ProbeCell>) {
    Canvas(Modifier.fillMaxWidth().height(90.dp).background(Color(0xffb7c8a5))) {
        val unit = minOf(size.width / 74f, size.height / 11f)
        val left = (size.width - unit * 71) / 2
        val top = (size.height - unit * 7) / 2
        cells.take(12).forEachIndexed { cell, character ->
            DisplayTextProbe.columns(character).forEachIndexed { column, bits ->
                for (row in 0..6) drawRect(
                    color = if (bits and (1 shl row) != 0) Color(0xff263b27) else Color(0xffacbd9c),
                    topLeft = Offset(left + (cell * 6 + column) * unit, top + row * unit),
                    size = Size(unit * 0.8f, unit * 0.8f))
            }
        }
    }
}

@Composable
fun ProbeDebugScreen(session: SessionProbe) {
    val state by session.state.collectAsState()
    MaterialTheme { Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(20.dp)) {
            Text("Debug observer — same session", style = MaterialTheme.typography.titleLarge)
            Text("Run ${state.runId} / revision ${state.revision} / A=${state.value}")
            Text("Request=${state.request} / scroll=${state.scroll}")
            Text("Variables=${state.variables}")
            Text("FOR=${state.loops} / GOSUB=${state.subroutines}")
            val program = remember { BasicProbeProgram.parse(BasicProbeSamples.source) }
            val memory = remember { ProgramMemoryProbe.measure(program.source) }
            Text("Estimated steps: ${memory.usedSteps} / ${memory.capacity} · over=${memory.exceedsCapacity} (probe accounting)")
            program.instructions.forEachIndexed { index, located ->
                Text("${if (index == state.instruction) ">" else " "} ${located.span.line}: ${program.source.substring(located.span.start, located.span.end)}")
            }
            Text("Source spans refer to the loaded probe source revision.")
        }
    } }
}
