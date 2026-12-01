import Foundation
import GameController

// Native boundary feasibility probe. Physical controller events are not claimed by snapshot tests.
func normalizedSnapshot(_ gamepad: GCExtendedGamepad) -> [String: Any] {
    return ["buttons": ["UP":gamepad.dpad.up.isPressed,"DOWN":gamepad.dpad.down.isPressed,"LEFT":gamepad.dpad.left.isPressed,"RIGHT":gamepad.dpad.right.isPressed,"SOUTH":gamepad.buttonA.isPressed,"EAST":gamepad.buttonB.isPressed],
            "axes": ["LX":gamepad.leftThumbstick.xAxis.value,"LY":-gamepad.leftThumbstick.yAxis.value]]
}

@main
struct ControllerApiProbe {
    static func main() throws {
        GCController.shouldMonitorBackgroundEvents = false
        let virtual = GCController.withExtendedGamepad()
        guard let pad = virtual.extendedGamepad else { fatalError("No extended profile") }
        var samples: [[String: Any]] = []
        samples.append(normalizedSnapshot(pad))
        pad.dpad.setValueForXAxis(-1, yAxis: 0)
        pad.buttonA.setValue(1)
        samples.append(normalizedSnapshot(pad))
        pad.dpad.setValueForXAxis(0, yAxis: 0)
        pad.buttonA.setValue(0)
        pad.leftThumbstick.xAxis.setValue(0.8)
        pad.leftThumbstick.yAxis.setValue(0.8)
        samples.append(normalizedSnapshot(pad))
        pad.leftThumbstick.xAxis.setValue(0.5)
        samples.append(normalizedSnapshot(pad))
        pad.leftThumbstick.xAxis.setValue(0.3)
        pad.leftThumbstick.yAxis.setValue(0)
        samples.append(normalizedSnapshot(pad))
        let report: [String: Any] = ["api":"Apple GameController", "physicalControllerCount":GCController.controllers().count,"virtualSnapshotSamples":samples,"scope":"Synthetic native snapshots, not physical controller operation"]
        let data = try JSONSerialization.data(withJSONObject:report,options:[.sortedKeys,.prettyPrinted])
        print(String(decoding:data,as:UTF8.self))
    }
}
