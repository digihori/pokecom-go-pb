import PBPlayerCore
import UIKit
import UniformTypeIdentifiers

final class PlayerViewController: UIViewController, UIDocumentPickerDelegate {
    private let player = PlayerController(
        preferencesSuite: ProcessInfo.processInfo.environment["PB_PLAYER_PREFERENCES_SUITE"]
    )
    private lazy var panel = PlayerPanel(engine: player)
    private let menu = UIButton(type: .system)
    private var display: PlayerDisplay?
    private var inputAlert: UIAlertController?
    private var loading = false

    deinit { player.close() }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .white
        view.addSubview(panel)
        menu.setImage(UIImage(systemName: "ellipsis"), for: .normal)
        menu.accessibilityLabel = "メニュー"
        menu.tintColor = .black
        menu.backgroundColor = UIColor.white.withAlphaComponent(0.75)
        menu.layer.cornerRadius = 22
        menu.addAction(UIAction { [weak self] _ in self?.showMenu() }, for: .touchUpInside)
        view.addSubview(menu)
        player.observe(display: { [weak self] display in self?.render(display) },
                       error: { [weak self] message in self?.showError(message) })
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let area = panelLayoutArea()
        let aspect = CGFloat(player.panelWidth / player.panelHeight)
        let width = min(area.width, area.height * aspect)
        let height = width / aspect
        panel.frame = CGRect(x: area.midX - width / 2, y: area.midY - height / 2, width: width, height: height)
        menu.frame = CGRect(x: panel.frame.maxX - 48, y: panel.frame.minY + 4, width: 44, height: 44)
    }

    private func panelLayoutArea() -> CGRect {
        let safe = view.safeAreaLayoutGuide.layoutFrame
        guard traitCollection.userInterfaceIdiom == .phone,
              let orientation = view.window?.windowScene?.effectiveGeometry.interfaceOrientation, orientation.isLandscape else { return safe }
        let bounds = view.bounds
        // The safe area can reserve space on both sides of a landscape iPhone.
        // Keep the camera side inset and leave room for the rounded opposite corners.
        let cornerInset: CGFloat = 14
        let verticalInset: CGFloat = 8
        let left = orientation == .landscapeRight ? safe.minX : bounds.minX + cornerInset
        let right = orientation == .landscapeLeft ? safe.maxX : bounds.maxX - cornerInset
        return CGRect(x: left, y: bounds.minY + verticalInset, width: max(0, right - left),
                      height: max(0, bounds.height - verticalInset * 2))
    }

    func setForeground(_ active: Bool) { player.foreground(active: active) }

    private func render(_ next: PlayerDisplay) {
        if display?.inputRequestId != next.inputRequestId {
            inputAlert?.dismiss(animated: true)
            inputAlert = nil
        }
        display = next
        panel.update(next)
    }

    private func showMenu() {
        guard let display, presentedViewController == nil else { return }
        let actions = UIAlertController(
            title: nil, message: display.sourceInfo.isEmpty ? nil : display.sourceInfo, preferredStyle: .actionSheet
        )
        func add(_ title: String, enabled: Bool = true, action: @escaping () -> Void) {
            let item = UIAlertAction(title: title, style: .default) { _ in action() }
            item.isEnabled = enabled
            actions.addAction(item)
        }
        add("開く", enabled: !loading && !display.running) { [weak self] in self?.openDocument() }
        add("サンプル読込", enabled: !loading && !display.running) { [weak self] in
            guard let self, let url = Bundle.main.url(forResource: "first-edition", withExtension: "bas") else { return }
            self.readProgram(url)
        }
        add("RUN", enabled: display.canRun && !loading) { [weak self] in self?.player.runProgram() }
        add("実行終了", enabled: display.running) { [weak self] in self?.player.endProgram() }
        add("入力欄…", enabled: display.inputTarget != nil || !display.running) { [weak self] in self?.showInput() }
        add(panel.fxSkin ? "PB-100 スキンに切替" : "FX-700P スキンに切替") { [weak self] in
            guard let self else { return }
            panel.fxSkin.toggle()
            player.saveSkin(enabled: panel.fxSkin)
        }
        add((display.memorySize == 544 ? "✓ " : "") + "標準メモリ（544ステップ）",
            enabled: !loading && !display.running) { [weak self] in self?.player.changeMemory(expanded: false) }
        add((display.memorySize == 1568 ? "✓ " : "") + "拡張メモリ（1568ステップ）",
            enabled: !loading && !display.running) { [weak self] in self?.player.changeMemory(expanded: true) }
        add("実行速度（\(player.speedPercent)%）") { [weak self] in self?.showSpeedOptions() }
        actions.addAction(UIAlertAction(title: "閉じる", style: .cancel))
        actions.popoverPresentationController?.sourceView = menu
        actions.popoverPresentationController?.sourceRect = menu.bounds
        present(actions, animated: true)
    }

    private func showSpeedOptions() {
        let options = UIAlertController(title: "実行速度", message: nil, preferredStyle: .actionSheet)
        for value in player.speedOptions {
            let percent = value.int32Value
            let mark = percent == player.speedPercent ? "✓ " : ""
            options.addAction(UIAlertAction(title: "\(mark)PB-100相当 \(percent)%", style: .default) {
                [weak self] _ in self?.player.changeSpeed(percent: percent)
            })
        }
        options.addAction(UIAlertAction(title: "閉じる", style: .cancel))
        options.popoverPresentationController?.sourceView = menu
        options.popoverPresentationController?.sourceRect = menu.bounds
        present(options, animated: true)
    }

    private func openDocument() {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.data], asCopy: true)
        picker.delegate = self
        present(picker, animated: true)
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        if let url = urls.first { readProgram(url) }
    }

    private func readProgram(_ url: URL) {
        guard !loading, display?.running == false else { return }
        loading = true
        Task { [weak self] in
            guard let self else { return }
            defer { loading = false }
            do {
                let text = try await Task.detached { try Self.readSource(url) }.value
                player.load(text: text, name: url.lastPathComponent)
            } catch {
                showError(error.localizedDescription)
            }
        }
    }

    nonisolated private static func readSource(_ url: URL) throws -> String {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        let limit = 1_048_576
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var data = Data()
        while data.count <= limit {
            guard let next = try handle.read(upToCount: min(64 * 1024, limit + 1 - data.count)), !next.isEmpty else { break }
            data.append(next)
        }
        guard data.count <= limit else { throw CocoaError(.fileReadTooLarge) }
        guard let text = String(data: data, encoding: .utf8) else { throw CocoaError(.fileReadInapplicableStringEncoding) }
        return text
    }

    private func showInput() {
        guard let display else { return }
        let alert = UIAlertController(title: display.inputTarget.map { "INPUT \($0)" } ?? display.mode,
                                      message: nil, preferredStyle: .alert)
        alert.addTextField {
            $0.text = display.draft
            $0.autocapitalizationType = .none
            $0.autocorrectionType = .no
            $0.smartQuotesType = .no
            $0.smartDashesType = .no
        }
        alert.addAction(UIAlertAction(title: "閉じる", style: .cancel) { [weak self] _ in self?.inputAlert = nil })
        alert.addAction(UIAlertAction(title: "EXE", style: .default) { [weak self, weak alert] _ in
            self?.inputAlert = nil
            self?.player.enterText(text: alert?.textFields?.first?.text ?? "", requestId: display.inputRequestId)
        })
        inputAlert = alert
        present(alert, animated: true)
    }

    private func showError(_ message: String) {
        guard presentedViewController == nil else { return }
        let alert = UIAlertController(title: "エラー", message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default))
        present(alert, animated: true)
    }
}
