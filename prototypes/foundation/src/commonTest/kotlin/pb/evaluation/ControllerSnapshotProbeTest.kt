package pb.evaluation

import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import kotlin.test.*

class ControllerSnapshotProbeTest {
    @Test fun nativeAppleSnapshotsReachCommonInputState() {
        // Captured using GCController.withExtendedGamepad(), no physical hardware claim.
        val snapshots=Json.decodeFromString<List<ControllerSnapshotProbe>>("""[{"axes":{"LX":0,"LY":0},"buttons":{"DOWN":false,"EAST":false,"LEFT":false,"RIGHT":false,"SOUTH":false,"UP":false}},{"axes":{"LX":0,"LY":0},"buttons":{"DOWN":false,"EAST":false,"LEFT":true,"RIGHT":false,"SOUTH":true,"UP":false}},{"axes":{"LX":0.800000011920929,"LY":-0.800000011920929},"buttons":{"DOWN":false,"EAST":false,"LEFT":false,"RIGHT":false,"SOUTH":false,"UP":false}},{"axes":{"LX":0.5,"LY":-0.800000011920929},"buttons":{"DOWN":false,"EAST":false,"LEFT":false,"RIGHT":false,"SOUTH":false,"UP":false}},{"axes":{"LX":0.30000001192092896,"LY":0},"buttons":{"DOWN":false,"EAST":false,"LEFT":false,"RIGHT":false,"SOUTH":false,"UP":false}}]""")
        val keys=KeyInputProbe();val pad=ProbeGamepad("native",keys)
        val expected=listOf(emptySet(),setOf("4","EXE"),setOf("6","8"),setOf("6","8"),emptySet())
        snapshots.forEachIndexed {i,snapshot->snapshot.applyTo(pad);assertEquals(expected[i],keys.snapshot.pressed,"snapshot $i")}
        pad.button("SOUTH",true);pad.disconnect();assertTrue(keys.snapshot.pressed.isEmpty())
    }
}
