package pb.evaluation

/** Logical identities are strings unrelated to legacy/PB wire codes. Mutable owner: session actor. */
data class PbKeyDefinition(val id: String,val legacyFaces: List<Int>,val faceLabels: List<String?>,val priority: Int)
enum class ProbeHostMode { LOGICAL, PHYSICAL }
data class ProbeKeyReading(val key: String,val normalText: String?,val legacyNumericCode: Int)
sealed interface ProbeKeyEffect {
    data class Insert(val text: String): ProbeKeyEffect
    data class Control(val id: String): ProbeKeyEffect
    data class Page(val page: Int): ProbeKeyEffect
}
data class ProbeKeySnapshot(
    val pressed: Set<String> = emptySet(),val reading: ProbeKeyReading? = null,
    val shift: Boolean = false,val extended: Boolean = false,val function: Boolean = false,
    val modePrefix: Boolean = false,val editMode: String = "RUN",val angle: String = "DEG",val page: Int = 0,
    val hostMode: ProbeHostMode = ProbeHostMode.LOGICAL,val focused: Boolean = true,
    val diagnosticText: String = "",val lastEffect: ProbeKeyEffect? = null
)
sealed interface ProbeInputEvent {
    data class PadButton(val device: String,val button: String,val pressed: Boolean): ProbeInputEvent
    data class PadAxis(val device: String,val axis: String,val value: Float): ProbeInputEvent
    data class PadDisconnected(val device: String): ProbeInputEvent
    data class Down(val owner: String,val key: String,val repeat: Boolean = false,val edit: Boolean = true): ProbeInputEvent
    data class Up(val owner: String): ProbeInputEvent
    data class Text(val text: String): ProbeInputEvent
    data class HostMode(val mode: ProbeHostMode): ProbeInputEvent
    data class Focus(val active: Boolean): ProbeInputEvent
    data class Disconnect(val devicePrefix: String): ProbeInputEvent
    data object ClearDiagnostic: ProbeInputEvent
}
class KeyInputProbe {
    private val definitions=ProbeKeyboardRegistry.keys.associateBy {it.id}
    private val active=mutableMapOf<String,String>()
    private val pads=mutableMapOf<String,ProbeGamepad>()
    private var state=ProbeKeySnapshot()
    val snapshot: ProbeKeySnapshot get() {
        val pressed=active.values.toSet()
        val normal=definitions.values.filter {it.id in pressed}.minByOrNull {it.priority}
        return state.copy(pressed=pressed,reading=normal?.let {ProbeKeyReading(it.id,it.faceLabels[0],it.legacyFaces[0])},shift=state.shift || "HOST_SHIFT" in pressed)
    }
    fun accept(event: ProbeInputEvent): Boolean {
        state=state.copy(lastEffect=null)
        when(event) {
            is ProbeInputEvent.PadButton -> {
                if(!Regex("[A-Za-z0-9_-]{1,64}").matches(event.device)) return false
                return pads.getOrPut(event.device) {ProbeGamepad(event.device,this)}.button(event.button,event.pressed)
            }
            is ProbeInputEvent.PadAxis -> {
                if(!Regex("[A-Za-z0-9_-]{1,64}").matches(event.device)) return false
                return pads.getOrPut(event.device) {ProbeGamepad(event.device,this)}.axis(event.axis,event.value)
            }
            is ProbeInputEvent.PadDisconnected -> {pads.remove(event.device)?.disconnect()}
            is ProbeInputEvent.Focus -> {
                active.clear();state=state.copy(focused=event.active,shift=false,function=false,modePrefix=false,lastEffect=null)
            }
            is ProbeInputEvent.HostMode -> {active.clear();state=state.copy(hostMode=event.mode,shift=false,function=false,modePrefix=false,lastEffect=null)}
            is ProbeInputEvent.Disconnect -> {active.keys.filter {it.startsWith(event.devicePrefix+":")}.forEach {active.remove(it)}}
            is ProbeInputEvent.Up -> {active.remove(event.owner)}
            ProbeInputEvent.ClearDiagnostic -> state=state.copy(diagnosticText="",lastEffect=null)
            is ProbeInputEvent.Text -> {
                if(!state.focused || state.hostMode!=ProbeHostMode.LOGICAL) return false
                // Atomic validation: no partial commit or silent substitution for IME/unsupported input.
                if(event.text.isEmpty() || event.text.length>128 || event.text.any {c -> c.code !in ProbeSymbolRegistry.ordinaryWireByCodePoint && ProbeSymbolRegistry.definitions.none { c.toString() in it.stringAliases }}) return false
                effect(ProbeKeyEffect.Insert(event.text))
            }
            is ProbeInputEvent.Down -> {
                if(!state.focused || event.owner.length>100) return false
                if(event.owner in active) {
                    // Probe repeat policy: only edit/navigation keys. No repeated SHIFT/EXE/STOP.
                    if(event.repeat && active[event.owner]==event.key && event.key in setOf("DEL","LA","RA","UA","DA")) effect(ProbeKeyEffect.Control(event.key))
                    return true
                }
                if(event.key !in definitions && event.key !in setOf("MODE","SHIFT","FUNC","HOST_SHIFT")) return false
                active[event.owner]=event.key
                if(!event.edit || event.key=="HOST_SHIFT") return true
                when(event.key) {
                    "SHIFT" -> state=state.copy(shift=!state.shift)
                    "FUNC" -> state=state.copy(function=!state.function)
                    "MODE" -> state=state.copy(modePrefix=!state.modePrefix)
                    else -> key(event.key)
                }
            }
        }
        return true
    }
    private fun effect(effect: ProbeKeyEffect) {
        val text=when(effect) {
            is ProbeKeyEffect.Insert -> (state.diagnosticText+effect.text).takeLast(256)
            is ProbeKeyEffect.Control -> if(effect.id=="AC") "" else state.diagnosticText
            else -> state.diagnosticText
        }
        state=state.copy(lastEffect=effect,diagnosticText=text)
    }
    private fun key(id: String) {
        if(state.modePrefix) {
            when(id) {
                "DOT" -> {state=state.copy(extended=!state.extended,modePrefix=false);return}
                "0","1" -> {state=state.copy(editMode=if(id=="0") "RUN" else "PRO",modePrefix=false);return}
                "4","5","6" -> {state=state.copy(angle=mapOf("4" to "DEG","5" to "RAD","6" to "GRAD").getValue(id),modePrefix=false);return}
            }
            // Unmapped MODE combinations are explicitly ignored by this probe.
            state=state.copy(modePrefix=false);return
        }
        val shifted=snapshot.shift
        val face=if(state.extended) {if(shifted) 3 else 2} else if(state.function) 4 else if(shifted) 1 else 0
        val code=definitions.getValue(id).legacyFaces[face]
        val label=definitions.getValue(id).faceLabels[face]
        when {
            code==0 -> Unit
            code in 0x80..0x89 -> {state=state.copy(page=code-0x80);effect(ProbeKeyEffect.Page(code-0x80))}
            code in 0x10..0x1e -> effect(ProbeKeyEffect.Control(mapOf(0x10 to "LA",0x11 to "RA",0x12 to "DA",0x13 to "UA",0x19 to "ANS",0x1a to "AC",0x1b to "EXE",0x1c to "STOP",0x1d to "DEL",0x1e to "INS")[code] ?: "UNMAPPED"))
            label!=null -> effect(ProbeKeyEffect.Insert(label))
        }
        state=state.copy(shift=false,function=false)
    }
}

/** OS edge snapshot: physical US-position identity is supplied by the platform, not guessed from text. */
data class ProbeHostKey(val owner: String,val physicalKey: String?,val logicalText: String? = null,val repeat: Boolean=false)
object ProbeHostMapper {
    fun down(event: ProbeHostKey,mode: ProbeHostMode): ProbeInputEvent.Down? {
        val key=if(mode==ProbeHostMode.PHYSICAL) event.physicalKey else when(val text=event.logicalText) {
            null -> event.physicalKey?.takeIf {it in setOf("EXE","DEL","AC","LA","RA","UA","DA","STOP","MODE","SHIFT","FUNC")}
            else -> when {text.length==1 && text[0].isLetterOrDigit() && text[0].code<128 -> text.uppercase();text==" "->"SPC";else->ProbeKeyboardRegistry.keys.firstOrNull {it.faceLabels[0]==text}?.id
                ?: ProbeKeyboardRegistry.keys.firstOrNull {text.length==1 && text in it.faceLabels}?.id}
        }
        return key?.let {ProbeInputEvent.Down(event.owner,it,event.repeat, mode==ProbeHostMode.PHYSICAL || it in setOf("EXE","DEL","AC","LA","RA","UA","DA","STOP","MODE","SHIFT","FUNC"))}
    }
}

/** Device-specific bindings + hysteresis; no dependency on OS button IDs in the interpreter. */
class ProbeGamepad(val id: String,private val keys: KeyInputProbe,private var bindings: Map<String,String> = defaultBindings) {
    private val axes=mutableMapOf<String,Int>()
    fun button(button: String,pressed: Boolean): Boolean {
        val owner="pad:$id:button:$button"
        return if(pressed) bindings[button]?.let {keys.accept(ProbeInputEvent.Down(owner,it))} ?: false else keys.accept(ProbeInputEvent.Up(owner))
    }
    fun axis(axis: String,value: Float): Boolean {
        if(axis !in setOf("LX","LY") || !value.isFinite() || value !in -1f..1f) return false
        val previous=axes[axis] ?: 0
        val next=when {value<=-0.6f -> -1;value>=0.6f -> 1;value in -0.4f..0.4f -> 0;else->previous}
        if(next!=previous) {
            keys.accept(ProbeInputEvent.Up("pad:$id:axis:$axis"))
            val button=if(axis=="LX") {if(next<0) "LEFT" else "RIGHT"} else {if(next<0) "UP" else "DOWN"}
            if(next!=0) bindings[button]?.let {keys.accept(ProbeInputEvent.Down("pad:$id:axis:$axis",it))}
            axes[axis]=next
        }
        return true
    }
    fun rebind(next: Map<String,String>) {disconnect();bindings=next.toMap()}
    fun disconnect() {keys.accept(ProbeInputEvent.Disconnect("pad:$id"));axes.clear()}
    companion object {val defaultBindings=mapOf("LEFT" to "4","RIGHT" to "6","UP" to "8","DOWN" to "2","SOUTH" to "EXE","EAST" to "STOP")}
}
