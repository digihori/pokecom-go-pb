import PBPlayerCore
import UIKit

final class PlayerPanel: UIView {
    private let engine: PlayerController
    private let skin = UIImageView()
    private let lcd = PlayerLCD()
    private let keys: [(PlayerKey, PanelButton)]

    var fxSkin: Bool {
        didSet {
            if !fxSkin { fxFunction = false }
            updateSkin()
        }
    }
    private var fxFunction = false

    init(engine: PlayerController) {
        self.engine = engine
        fxSkin = engine.fxSkin
        keys = engine.keys.map { ($0, PanelButton(type: .custom)) }
        super.init(frame: .zero)
        skin.contentMode = .scaleToFill
        addSubview(skin)
        addSubview(lcd)
        for (key, button) in keys {
            let id = key.id
            button.accessibilityLabel = key.label
            button.accessibilityIdentifier = "key-\(id)"
            button.onHold = { [weak self] held in self?.engine.keyHeld(id: id, held: held) }
            button.onPress = { [weak self] in self?.press(id) }
            button.repeatable = engine.isRepeatableKey(id: id)
            button.addTarget(button, action: #selector(PanelButton.activate), for: .touchUpInside)
            addSubview(button)
        }
        updateSkin()
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Storyboard initialization is unsupported") }

    override func layoutSubviews() {
        super.layoutSubviews()
        skin.frame = bounds
        lcd.frame = frame(for: engine.lcdBounds)
        for (key, button) in keys { button.frame = frame(for: key.bounds) }
    }

    func update(_ display: PlayerDisplay) { lcd.update(display, function: fxFunction) }

    private func frame(for region: PlayerRegion) -> CGRect {
        let scaleX = bounds.width / CGFloat(engine.panelWidth)
        let scaleY = bounds.height / CGFloat(engine.panelHeight)
        return CGRect(x: CGFloat(region.x) * scaleX, y: CGFloat(region.y) * scaleY,
                      width: CGFloat(region.width) * scaleX, height: CGFloat(region.height) * scaleY)
    }

    private func updateSkin() {
        let name = fxSkin ? (fxFunction ? "fx700p-f-skin" : "fx700p-skin") : "pb100-skin"
        if let url = Bundle.main.url(forResource: name, withExtension: "png") {
            skin.image = UIImage(contentsOfFile: url.path)
        }
        for (key, button) in keys { button.isHidden = key.fxOnly && !fxSkin }
        lcd.function = fxFunction
    }

    private func press(_ id: String) {
        if id == "FUNCTION" {
            fxFunction.toggle()
            updateSkin()
        } else {
            engine.press(id: id, functionSkin: fxFunction)
        }
    }
}

private final class PanelButton: UIButton {
    var onHold: ((Bool) -> Void)?
    var onPress: (() -> Void)?
    var repeatable = false
    private var repeatTimer: Timer?
    private var repeated = false

    override func beginTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        guard super.beginTracking(touch, with: event) else { return false }
        repeated = false
        onHold?(true)
        if repeatable { scheduleRepeat(after: 0.4) }
        return true
    }

    override func endTracking(_ touch: UITouch?, with event: UIEvent?) {
        stopRepeating()
        super.endTracking(touch, with: event)
    }

    override func cancelTracking(with event: UIEvent?) {
        stopRepeating()
        super.cancelTracking(with: event)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil && isTracking { stopRepeating() }
    }

    @objc func activate() {
        if !repeated { onPress?() }
        repeated = false
    }

    private func scheduleRepeat(after interval: TimeInterval) {
        repeatTimer = Timer.scheduledTimer(withTimeInterval: interval, repeats: false) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self, self.isTracking, self.isTouchInside, self.window != nil else { return }
                self.repeated = true
                self.onPress?()
                self.scheduleRepeat(after: 0.08)
            }
        }
    }

    private func stopRepeating() {
        repeatTimer?.invalidate()
        repeatTimer = nil
        onHold?(false)
    }

    override var isHighlighted: Bool {
        didSet { backgroundColor = isHighlighted ? UIColor.black.withAlphaComponent(0.34) : .clear }
    }
}

private final class PlayerLCD: UIView {
    private let active = UIColor(red: 56/255, green: 66/255, blue: 64/255, alpha: 1)
    private let inactive = UIColor(red: 216/255, green: 222/255, blue: 222/255, alpha: 1)
    private var display: PlayerDisplay?
    private var cells: [Int] = []
    private var timer: Timer?
    private var blinkOn = true
    var function = false { didSet { if oldValue != function { setNeedsDisplay() } } }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = UIColor(red: 235/255, green: 253/255, blue: 254/255, alpha: 1)
        isAccessibilityElement = true
        accessibilityIdentifier = "LCD"
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Storyboard initialization is unsupported") }

    func update(_ next: PlayerDisplay, function: Bool) {
        let changedColumns = display?.cursor != next.cursor || display?.blinkDigit != next.blinkDigit
        let nextCells = next.cells.map(\.intValue)
        let changed = changedColumns || cells != nextCells || display?.angle != next.angle ||
            display?.mode != next.mode || display?.shifted != next.shifted ||
            display?.extended != next.extended || display?.stopped != next.stopped ||
            display?.trace != next.trace || display?.blockCursor != next.blockCursor ||
            display?.remainingSteps != next.remainingSteps
        display = next
        cells = nextCells
        self.function = function
        accessibilityLabel = next.text.isEmpty ? "LCD" : "LCD \(next.text)"
        if next.mode == "WRT" {
            accessibilityLabel = (accessibilityLabel ?? "LCD") + playerText(" 残り\(next.remainingSteps) ステップ", " \(next.remainingSteps) steps remaining")
        }
        if changedColumns { restartBlink() }
        if changed { setNeedsDisplay() }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        restartBlink()
    }

    private func restartBlink() {
        timer?.invalidate()
        timer = nil
        blinkOn = true
        guard window != nil, let display, display.cursor >= 0 || display.blinkDigit >= 0 else { return }
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                self?.blinkOn.toggle()
                self?.setNeedsDisplay()
            }
        }
    }

    override func draw(_ rect: CGRect) {
        guard let context = UIGraphicsGetCurrentContext(), let display else { return }
        context.scaleBy(x: bounds.width / 589, y: bounds.height / 141)
        func legend(_ text: String, _ x: CGFloat, _ baseline: CGFloat, _ enabled: Bool = false) {
            (text as NSString).draw(at: CGPoint(x: x, y: baseline - 19),
                                    withAttributes: [.font: UIFont.boldSystemFont(ofSize: 20),
                                                     .foregroundColor: enabled ? active : inactive])
        }
        legend("EXT", 28, 32, display.extended)
        legend("S", 77, 20, display.shifted)
        legend("F", 78, 41, function)
        legend("RUN", 98, 22, display.mode == "RUN")
        legend("WRT", 98, 41, display.mode == "WRT")
        legend("DEG", 153, 32, display.angle == "DEG")
        legend("RAD", 198, 32, display.angle == "RAD")
        legend("GRA", 244, 32, display.angle == "GRAD")
        legend("TR", 309, 32, display.trace)
        legend("PRT", 465, 32)
        legend("STOP", 519, 32, display.stopped)
        context.setFillColor(active.cgColor)
        for segment in display.memorySegments {
            context.fill(CGRect(x: CGFloat(segment.x), y: CGFloat(segment.y),
                                width: CGFloat(segment.width), height: CGFloat(segment.height)))
        }
        for cell in 0..<12 {
            for column in 0..<5 {
                let bits = cells[cell * 5 + column]
                for row in 0..<7 {
                    let lit: Bool
                    if blinkOn && display.cursor == cell { lit = display.blockCursor || row == 6 }
                    else if !blinkOn && display.blinkDigit == cell { lit = false }
                    else { lit = bits & (1 << row) != 0 }
                    context.setFillColor((lit ? active : inactive).cgColor)
                    let x = CGFloat(17 + cell * 47 + column * 8)
                    let y = 64 + CGFloat(row) * 9.4
                    context.fill(CGRect(x: x, y: y, width: 6.5, height: 7.7))
                }
            }
        }
    }
}
