package pb.evaluation

import kotlinx.serialization.Serializable

/** OS-native snapshot adapter. The platform must normalize axis orientation and device lifetime. */
@Serializable
data class ControllerSnapshotProbe(val buttons: Map<String,Boolean>,val axes: Map<String,Float>) {
    fun applyTo(gamepad: ProbeGamepad) {
        buttons.forEach {(button,pressed)->gamepad.button(button,pressed)}
        axes.forEach {(axis,value)->gamepad.axis(axis,value)}
    }
}
