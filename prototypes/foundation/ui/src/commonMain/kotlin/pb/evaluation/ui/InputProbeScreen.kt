package pb.evaluation.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pb.evaluation.*

/** Input diagnostic surface, not the final PB case/keyboard artwork or complete line editor. */
@Composable
fun InputProbeScreen(session:SessionProbe,physicalSupported:Boolean) {
    val state by session.state.collectAsState();val scope=rememberCoroutineScope()
    fun send(e:ProbeInputEvent) {scope.launch {session.submit(ProbeCommand.KeyInput(e))}}
    val k=state.keyboard
    MaterialTheme {Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            Text("PB keyboard input probe",style=MaterialTheme.typography.titleLarge)
            Text("Input: ${k.hostMode} · Physical API: $physicalSupported · focus=${k.focused}")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick={send(ProbeInputEvent.HostMode(ProbeHostMode.LOGICAL))}) {Text("Logical")}
                OutlinedButton(enabled=physicalSupported,onClick={send(ProbeInputEvent.HostMode(ProbeHostMode.PHYSICAL))}) {Text("Physical")}
                OutlinedButton(onClick={send(ProbeInputEvent.ClearDiagnostic)}) {Text("Clear input")}
            }
            Text("RUN/PRO=${k.editMode} · ${k.angle} · P${k.page} · SHIFT=${k.shift} · EXT=${k.extended} · F=${k.function}")
            Text("Held=${k.pressed.sorted()} · KEY(legacy)=${k.reading?.legacyNumericCode ?: 0}")
            Text("Typed: ${k.diagnosticText.ifEmpty {"(empty)"}}")
            Text("Last action: ${k.lastEffect}")
            LcdProbe(state.lcdCells)
            Text("Old key faces below; F/up/down include old app extensions. F1=SHIFT, F2=MODE, F3=F.")
            val rows=listOf(listOf("MODE","SHIFT","FUNC","LA","RA","UA","DA"),"QWERTYUIOP".map {it.toString()},"ASDFGHJKL".map {it.toString()}+"ANS","ZXCVBNM".map {it.toString()}+listOf("SPC","EQ","EXP"),listOf("AC","DEL","STOP","DIV"),listOf("7","8","9","MLT"),listOf("4","5","6","MINUS"),listOf("1","2","3","PLS"),listOf("0","DOT","EXE"))
            rows.forEach {row -> Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                row.forEach {id ->
                    val definition=ProbeKeyboardRegistry.keys.firstOrNull {it.id==id}
                    val label=when(id) {"SPC"->"SPC";"EXP"->"EXP";"FUNC"->"F";"LA"->"←";"RA"->"→";"UA"->"↑";"DA"->"↓";"AC","DEL","STOP","EXE","MODE","SHIFT","ANS"->id;else->definition?.faceLabels?.get(0) ?: id}
                    Surface(modifier=Modifier.width(71.dp).height(49.dp).semantics {
                        contentDescription="PB key $id";role=Role.Button
                        onClick {send(ProbeInputEvent.Down("soft:$id",id));send(ProbeInputEvent.Up("soft:$id"));true}
                    }.pointerInput(id) {detectTapGestures(onPress={
                        send(ProbeInputEvent.Down("soft:$id",id))
                        try {tryAwaitRelease()} finally {send(ProbeInputEvent.Up("soft:$id"))}
                    })},color=if(id in k.pressed) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),shape=MaterialTheme.shapes.small) {
                        Column(Modifier.padding(4.dp)) {
                            Text(label)
                            definition?.faceLabels?.get(1)?.takeIf {it!=label}?.let {Text(it,style=MaterialTheme.typography.labelSmall)}
                        }
                    }
                }
            } }
            Text("Mode/angle/page are input-state diagnostics. They do not change the limited BASIC runtime yet.")
        }
    }}
}
