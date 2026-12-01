package pb.evaluation

import kotlinx.coroutines.*
import kotlinx.serialization.json.*

fun main() = runBlocking {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val runtime = Runtime.getRuntime()
    fun usedHeap() = runtime.totalMemory() - runtime.freeMemory()
    val program = BasicProbeProgram.parse("10 A=A+1:GOTO10")
    val session = SessionProbe(scope, program = program)
    val pauses = mutableListOf<Double>()
    try {
        repeat(100) { val short = SessionProbe(scope, program = program); short.submit(ProbeCommand.Start); short.close() }
        System.gc(); delay(200); val before = usedHeap()
        session.submit(ProbeCommand.Speed(1)); session.submit(ProbeCommand.Start)
        repeat(30) {
            delay(20)
            val start = System.nanoTime()
            check(session.submit(ProbeCommand.Pause).accepted)
            pauses += (System.nanoTime() - start) / 1e6
            check(session.submit(ProbeCommand.Resume).accepted)
        }
        val samples = mutableListOf<Long>()
        repeat(6) { delay(5000); samples += usedHeap() }
        session.submit(ProbeCommand.Pause)
        val finalValue = session.state.value.variables['A'] ?: "0"
        session.close(); System.gc(); delay(200)
        val after = usedHeap()
        val sorted = pauses.sorted()
        println(buildJsonObject {
            put("durationSeconds",30); put("pauseSamples",pauses.size)
            put("pauseP50Millis",sorted[sorted.size/2]); put("pauseP95Millis",sorted[(sorted.size*95/100).coerceAtMost(sorted.lastIndex)])
            put("pauseMaxMillis",sorted.last()); put("provisional100msTargetMet",sorted.last() <= 100)
            put("counter",finalValue); put("heapBeforeGcBaselineBytes",before); put("heapAfterCloseGcBytes",after)
            put("heapDeltaBytes",after-before); put("heapSamplesBytes",JsonArray(samples.map { JsonPrimitive(it) }))
            put("scope","macOS JVM probe only; not a proof of no leaks or mobile performance")
        })
    } finally { session.close(); scope.cancel() }
}
