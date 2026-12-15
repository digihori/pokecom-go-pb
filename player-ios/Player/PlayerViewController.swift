@preconcurrency import AVFoundation
import PBPlayerCore
import UIKit
import UniformTypeIdentifiers

func playerText(_ japanese: String, _ english: String) -> String {
    Bundle.main.preferredLocalizations.first?.hasPrefix("ja") == true ? japanese : english
}

final class PlayerViewController: UIViewController, UIDocumentPickerDelegate, AVAudioPlayerDelegate {
    private let player = PlayerController(
        preferencesSuite: ProcessInfo.processInfo.environment["PB_PLAYER_PREFERENCES_SUITE"]
    )
    private lazy var panel = PlayerPanel(engine: player)
    private let menu = UIButton(type: .system)
    private var display: PlayerDisplay?
    private var loading = false
    private struct OpenProgram {
        let url: URL
        let bank: Int32
        var text: String
    }
    private var openProgram: OpenProgram?
    private var exportDirectory: URL?
    private weak var cassettePicker: UIDocumentPickerViewController?
    private weak var wavePlaybackPicker: UIDocumentPickerViewController?
    private var wavePlayer: AVAudioPlayer?
    private var beepPlayers: [AVAudioPlayer] = []
    private weak var wavePlaybackDialog: WavePlaybackDialog?
    private var waveProgressTimer: Timer?
    private var waveReadTask: Task<Void, Never>?
    private var waveAudioSessionActive = false

    deinit { player.close() }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }

    override func viewDidLoad() {
        super.viewDidLoad()
        NotificationCenter.default.addObserver(self, selector: #selector(stopWaveOnBackground(_:)),
                                               name: UIApplication.didEnterBackgroundNotification, object: nil)
        player.onCassetteFile { [weak self] name, data in self?.pickCassette(name: name, data: data) }
        player.observeBeep { [weak self] wave in self?.playBasicBeep(wave) }
        view.backgroundColor = .white
        view.addSubview(panel)
        menu.setImage(UIImage(systemName: "ellipsis"), for: .normal)
        menu.accessibilityLabel = playerText("メニュー", "Menu")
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
        let bounds = view.bounds
        guard traitCollection.userInterfaceIdiom == .phone,
              safe.minX > bounds.minX || safe.maxX < bounds.maxX,
              let orientation = view.window?.windowScene?.effectiveGeometry.interfaceOrientation, orientation.isLandscape else { return safe }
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
        display = next
        panel.update(next)
    }

    private func showMenu() {
        guard let display, presentedViewController == nil else { return }
        let actions = UIAlertController(title: nil, message: display.sourceInfo.isEmpty ? nil : display.sourceInfo,
                                        preferredStyle: .actionSheet)
        add(to: actions, playerText("ソースファイル", "Source Files")) { [weak self] in self?.showPrograms() }
        add(to: actions, playerText("設定", "Settings")) { [weak self] in self?.showSettings() }
        add(to: actions, playerText("ヘルプ", "Help")) { [weak self] in self?.showHelp() }
        add(to: actions, playerText("バージョン情報", "About")) { [weak self] in self?.showAbout() }
        presentMenu(actions)
    }

    private func showPrograms() {
        let actions = UIAlertController(title: playerText("ソースファイル", "Source Files"), message: nil,
                                        preferredStyle: .actionSheet)
        let ready = !loading && display?.running == false
        add(to: actions, playerText("開く（.bas）…", "Open (.bas)…"), enabled: ready) { [weak self] in self?.openDocument() }
        add(to: actions, playerText("上書き保存", "Save"), enabled: ready && openProgram != nil) { [weak self] in self?.overwriteProgram() }
        add(to: actions, playerText("名前をつけて保存（.bas）", "Save As (.bas)"), enabled: ready) { [weak self] in self?.chooseSaveAs() }
        add(to: actions, playerText("QR読込", "Scan QR"), enabled: ready) { [weak self] in self?.openQrScanner() }
        add(to: actions, playerText("WAV再生", "Play WAV"), enabled: ready) { [weak self] in self?.pickWaveForPlayback() }
        presentMenu(actions)
    }

    private func pickWaveForPlayback() {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.wav], asCopy: true)
        wavePlaybackPicker = picker
        picker.delegate = self
        present(picker, animated: true)
    }

    private func showWavePlayback(_ url: URL) {
        stopWavePlayback()
        let dialog = WavePlaybackDialog(filename: url.lastPathComponent)
        dialog.onPlay = { [weak self, weak dialog] in
            guard let self, let dialog else { return }
            prepareWave(url, for: dialog)
        }
        dialog.onStop = { [weak self] in self?.stopWavePlayback() }
        wavePlaybackDialog = dialog
        present(dialog, animated: true)
    }

    private func prepareWave(_ url: URL, for dialog: WavePlaybackDialog) {
        dialog.setPlayEnabled(false)
        waveReadTask = Task { [weak self, weak dialog] in
            let data = await Task.detached {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize
                guard let size, size <= 64 * 1024 * 1024,
                      let waveform = try? Data(contentsOf: url, options: .mappedIfSafe) else { return nil as String? }
                return waveform.base64EncodedString()
            }.value
            guard !Task.isCancelled, let self, let dialog, wavePlaybackDialog === dialog else { return }
            if let data {
                player.prepareWavePlayback(base64: data) { [weak self, weak dialog] conditioned in
                    guard let self, let dialog, wavePlaybackDialog === dialog else { return }
                    playWave(url, conditioned: conditioned.flatMap { Data(base64Encoded: $0) }, in: dialog)
                }
            } else {
                playWave(url, conditioned: nil, in: dialog)
            }
        }
    }

    private func playBasicBeep(_ wave: String) {
        guard UIApplication.shared.applicationState == .active,
              let data = Data(base64Encoded: wave),
              let audio = try? AVAudioPlayer(data: data) else { return }
        beepPlayers.removeAll { !$0.isPlaying }
        if audio.play() { beepPlayers.append(audio) }
    }

    private func playWave(_ url: URL, conditioned: Data?, in dialog: WavePlaybackDialog) {
        do {
            let audio: AVAudioPlayer
            if let conditioned {
                audio = try AVAudioPlayer(data: conditioned)
            } else {
                audio = try AVAudioPlayer(contentsOf: url)
            }
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback)
            try session.setActive(true)
            waveAudioSessionActive = true
            wavePlayer = audio
            audio.delegate = self
            dialog.update(elapsed: 0, total: audio.duration)
            guard audio.play() else { throw CocoaError(.fileReadCorruptFile) }
            waveProgressTimer = Timer.scheduledTimer(withTimeInterval: 0.2, repeats: true) { [weak self] _ in
                Task { @MainActor [weak self] in self?.updateWaveProgress() }
            }
        } catch {
            stopWavePlayback()
            showError(playerText("WAVを再生できませんでした。", "Could not play the WAV file."))
        }
    }

    private func updateWaveProgress() {
        if let wavePlayer {
            wavePlaybackDialog?.update(elapsed: wavePlayer.currentTime, total: wavePlayer.duration)
        }
    }

    @objc private func stopWaveOnBackground(_ notification: Notification) {
        beepPlayers.forEach { $0.stop() }
        beepPlayers.removeAll()
        stopWavePlayback()
    }

    private func releaseWaveAudio() {
        waveReadTask?.cancel()
        waveReadTask = nil
        waveProgressTimer?.invalidate()
        waveProgressTimer = nil
        wavePlayer?.stop()
        wavePlayer = nil
        if waveAudioSessionActive {
            waveAudioSessionActive = false
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    private func stopWavePlayback() {
        releaseWaveAudio()
        if let dialog = wavePlaybackDialog, !dialog.isBeingDismissed, presentedViewController === dialog {
            dialog.dismiss(animated: true)
        }
        wavePlaybackDialog = nil
    }

    nonisolated func audioPlayerDidFinishPlaying(_ audio: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor [weak self] in
            guard let self, wavePlayer === audio else { return }
            if flag {
                wavePlaybackDialog?.update(elapsed: audio.duration, total: audio.duration)
                releaseWaveAudio()
                wavePlaybackDialog?.setPlayEnabled(true)
            } else {
                stopWavePlayback()
                showError(playerText("WAVを再生できませんでした。", "Could not play the WAV file."))
            }
        }
    }

    private func showSettings() {
        let settings = UIViewController()
        settings.modalPresentationStyle = traitCollection.userInterfaceIdiom == .pad ? .formSheet : .fullScreen
        settings.preferredContentSize = CGSize(width: 420, height: 420)
        settings.view.backgroundColor = .systemBackground

        let scroll = UIScrollView()
        scroll.delaysContentTouches = false
        scroll.translatesAutoresizingMaskIntoConstraints = false
        let rows = UIStackView()
        rows.translatesAutoresizingMaskIntoConstraints = false
        rows.axis = .vertical
        rows.spacing = 4
        settings.view.addSubview(scroll)
        scroll.addSubview(rows)
        let safe = settings.view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            scroll.topAnchor.constraint(equalTo: safe.topAnchor),
            scroll.bottomAnchor.constraint(equalTo: safe.bottomAnchor),
            scroll.leadingAnchor.constraint(equalTo: safe.leadingAnchor),
            scroll.trailingAnchor.constraint(equalTo: safe.trailingAnchor),
            rows.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor, constant: 12),
            rows.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor, constant: -12),
            rows.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor, constant: 20),
            rows.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor, constant: -20),
            rows.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor, constant: -40),
        ])

        addSettingsHeading(playerText("設定", "Settings"), to: rows)
        addSettingsRow(playerText("CPU速度（\(player.speedPercent)%）", "CPU speed (\(player.speedPercent)%)"), to: rows) {
            [weak self, weak settings, weak rows] in
            guard let self, let settings, let rows else { return }
            let options = player.speedOptions.map {
                let percent = $0.int32Value
                return SettingChoice(title: "\(percent)%", selected: percent == self.player.speedPercent) { [weak self] in
                    self?.player.changeSpeed(percent: percent)
                }
            }
            showSettingChoices(playerText("CPU速度", "CPU speed"), options: options, in: settings, rows: rows)
        }
        addSettingsRow(playerText("スキン切替", "Skin"), to: rows) { [weak self, weak settings, weak rows] in
            guard let self, let settings, let rows else { return }
            let options = [(false, "PB-100"), (true, "FX-700P")].map { enabled, title in
                SettingChoice(title: title, selected: self.panel.fxSkin == enabled) { [weak self] in
                    self?.panel.fxSkin = enabled
                    self?.player.saveSkin(enabled: enabled)
                }
            }
            showSettingChoices(playerText("スキン切替", "Skin"), options: options, in: settings, rows: rows)
        }
        addSettingsRow(playerText("メモリ設定", "Memory"), to: rows, enabled: !loading && display?.running == false) {
            [weak self, weak settings, weak rows] in
            guard let self, let settings, let rows else { return }
            let options = [
                SettingChoice(title: playerText("標準（544ステップ）", "Standard (544 steps)"), selected: display?.memorySize == 544) {
                    [weak self] in self?.player.changeMemory(expanded: false)
                },
                SettingChoice(title: playerText("拡張（1568ステップ）", "Expanded (1568 steps)"), selected: display?.memorySize == 1568) {
                    [weak self] in self?.player.changeMemory(expanded: true)
                },
            ]
            showSettingChoices(playerText("メモリ設定", "Memory"), options: options, in: settings, rows: rows)
        }
        addSettingsHeading(playerText("BASIC動作モード", "BASIC Mode"), to: rows)
        for value in player.basicModeOptions {
            addSettingsRow(player.basicModeLabel(value: value), to: rows, enabled: !loading, selected: value == player.basicMode) {
                [weak self, weak settings] in
                settings?.dismiss(animated: true) { self?.player.changeBasicMode(value: value) }
            }
        }
        let cassetteTitle = playerText("カセット変換の機種", "Cassette Model")
        addSettingsRow(cassetteTitle, to: rows, enabled: !loading) { [weak self, weak settings, weak rows] in
            guard let self, let settings, let rows else { return }
            let options = player.cassetteModelOptions.map { label in
                SettingChoice(title: label, selected: label == self.player.cassetteModel) { [weak self] in
                    self?.player.changeCassetteModel(label: label)
                }
            }
            showSettingChoices(cassetteTitle, options: options, in: settings, rows: rows)
        }
        addSettingsRow(playerText("閉じる", "Close"), to: rows) { [weak settings] in settings?.dismiss(animated: true) }
        present(settings, animated: true)
    }

    private struct SettingChoice {
        let title: String
        let selected: Bool
        let apply: () -> Void
    }

    private func showSettingChoices(_ title: String, options: [SettingChoice], in settings: UIViewController, rows: UIStackView) {
        for view in rows.arrangedSubviews { view.removeFromSuperview() }
        addSettingsHeading(title, to: rows)
        for option in options {
            addSettingsRow(option.title, to: rows, selected: option.selected) { [weak settings] in
                settings?.dismiss(animated: true, completion: option.apply)
            }
        }
        addSettingsRow(playerText("閉じる", "Close"), to: rows) { [weak settings] in settings?.dismiss(animated: true) }
    }

    private func addSettingsHeading(_ title: String, to rows: UIStackView) {
        let label = UILabel()
        label.text = title
        label.font = .preferredFont(forTextStyle: .headline)
        label.accessibilityTraits.insert(.header)
        rows.addArrangedSubview(label)
    }

    private func addSettingsRow(_ title: String, to rows: UIStackView, enabled: Bool = true, selected: Bool = false,
                                action: @escaping () -> Void) {
        let button = UIButton(type: .system)
        button.setTitle((selected ? "✓ " : "") + title, for: .normal)
        button.contentHorizontalAlignment = .leading
        button.accessibilityLabel = title
        if selected { button.accessibilityTraits.insert(.selected) }
        button.isEnabled = enabled
        button.heightAnchor.constraint(greaterThanOrEqualToConstant: 42).isActive = true
        button.addAction(UIAction { _ in action() }, for: .touchUpInside)
        rows.addArrangedSubview(button)
    }

    private func add(to actions: UIAlertController, _ title: String, enabled: Bool = true, action: @escaping () -> Void) {
        let item = UIAlertAction(title: title, style: .default) { _ in action() }
        item.isEnabled = enabled
        actions.addAction(item)
    }

    private func presentMenu(_ actions: UIAlertController) {
        actions.addAction(UIAlertAction(title: playerText("閉じる", "Close"), style: .cancel))
        actions.popoverPresentationController?.sourceView = menu
        actions.popoverPresentationController?.sourceRect = menu.bounds
        present(actions, animated: true)
    }

    private func showHelp() {
        let actions = UIAlertController(title: playerText("ヘルプ", "Help"), message: nil, preferredStyle: .actionSheet)
        let playerTitle = playerText("Playerとは", "What is Player?")
        let atelierTitle = playerText("Atelierについて", "About Atelier")
        add(to: actions, playerTitle) { [weak self] in self?.showDocument(title: playerTitle, name: "player") }
        add(to: actions, atelierTitle) { [weak self] in self?.showDocument(title: atelierTitle, name: "atelier") }
        presentMenu(actions)
    }

    private func showAbout() {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
        let actions = UIAlertController(title: "Pokecom PB Player",
                                        message: playerText("バージョン \(version)", "Version \(version)"),
                                        preferredStyle: .actionSheet)
        let licenses = playerText("ライセンス情報", "Licenses")
        let privacy = playerText("プライバシーポリシー", "Privacy Policy")
        add(to: actions, licenses) { [weak self] in self?.showDocument(title: licenses, name: "licenses") }
        add(to: actions, privacy) { [weak self] in self?.showDocument(title: privacy, name: "privacy") }
        presentMenu(actions)
    }

    private func showDocument(title: String, name: String) {
        let directory = "player-content/\(playerText("ja", "en"))"
        guard let url = Bundle.main.url(forResource: name, withExtension: "md", subdirectory: directory),
              let body = try? String(contentsOf: url, encoding: .utf8) else {
            showError(playerText("文書を表示できませんでした。", "Could not open the document."))
            return
        }
        var licenses: (mit: String, apache: String)?
        if name == "licenses" {
            guard let mitURL = Bundle.main.url(forResource: "LICENSE", withExtension: nil),
                  let apacheURL = Bundle.main.url(forResource: "apache-2.0", withExtension: "txt", subdirectory: "player-content"),
                  let mit = try? String(contentsOf: mitURL, encoding: .utf8),
                  let apache = try? String(contentsOf: apacheURL, encoding: .utf8) else {
                showError(playerText("ライセンス本文を表示できませんでした。", "Could not open the license text."))
                return
            }
            licenses = (mit, apache)
        }
        let page = UIViewController()
        page.title = title
        page.view.backgroundColor = .systemBackground
        let text = UITextView()
        let html = player.documentHtml(markdown: body, mit: licenses?.mit, apache: licenses?.apache)
        let fontSize = UIFont.preferredFont(forTextStyle: .body).pointSize
        let foreground = traitCollection.userInterfaceStyle == .dark ? "#f2f2f7" : "#171717"
        let styled = "<meta charset=\"utf-8\"><style>body { font: \(fontSize)px -apple-system; color: \(foreground); }</style>" + html
        text.attributedText = try? NSAttributedString(data: Data(styled.utf8),
            options: [.documentType: NSAttributedString.DocumentType.html], documentAttributes: nil)
        if text.attributedText == nil { text.text = body }
        text.isEditable = false
        text.textContainerInset = UIEdgeInsets(top: 12, left: 16, bottom: 12, right: 16)
        text.translatesAutoresizingMaskIntoConstraints = false
        page.view.addSubview(text)
        let safe = page.view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            text.topAnchor.constraint(equalTo: safe.topAnchor),
            text.bottomAnchor.constraint(equalTo: safe.bottomAnchor),
            text.leadingAnchor.constraint(equalTo: safe.leadingAnchor),
            text.trailingAnchor.constraint(equalTo: safe.trailingAnchor)
        ])
        page.navigationItem.rightBarButtonItem = UIBarButtonItem(
            title: playerText("閉じる", "Close"), primaryAction: UIAction { [weak page] _ in page?.dismiss(animated: true) }
        )
        present(UINavigationController(rootViewController: page), animated: true)
    }

    private func openQrScanner() {
        Task { @MainActor [weak self] in
            let granted = await AVCaptureDevice.requestAccess(for: .video)
            guard let self else { return }
            guard granted else {
                showError(playerText("カメラの使用を許可してください。", "Allow camera access to scan QR codes."))
                return
            }
            do {
                let scanner = try ProgramQrScanner { [weak self] payload in
                    self?.confirmQrProgram(payload)
                }
                scanner.modalPresentationStyle = .fullScreen
                present(scanner, animated: true)
            } catch {
                showError(playerText("QR読み取り用のカメラを利用できません。", "The camera is unavailable."))
            }
        }
    }

    private func confirmQrProgram(_ payload: String) {
        guard let source = ProgramQrDecoderKt.decodeProgramQr(payload: payload) else {
            showError(playerText("Pokecom PBのプログラムQRを読み取れませんでした。", "Could not read the Pokecom PB program QR code."))
            return
        }
        let confirmation = UIAlertController(title: playerText("QRからプログラムを読み込む", "Load from QR"),
            message: playerText("現在の全バンクをQRの内容で置き換えますか？", "Replace all program banks with the QR contents?"), preferredStyle: .alert)
        confirmation.addAction(UIAlertAction(title: playerText("キャンセル", "Cancel"), style: .cancel))
        confirmation.addAction(UIAlertAction(title: playerText("読み込む", "Load"), style: .default) { [weak self] _ in
            self?.player.load(text: source, name: playerText("QRから読み込み", "Loaded from QR")) { [weak self] accepted in
                if accepted.boolValue { self?.openProgram = nil }
            }
        })
        present(confirmation, animated: true)
    }

    private func openDocument() {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.data], asCopy: false)
        picker.delegate = self
        present(picker, animated: true)
    }

    private func chooseSaveAs() {
        guard let bank = display?.bank else { return }
        let actions = UIAlertController(title: playerText("名前をつけて保存（.bas）", "Save As (.bas)"),
                                        message: nil, preferredStyle: .actionSheet)
        add(to: actions, playerText("全バンク…", "All Banks…")) { [weak self] in self?.saveDocument(bank: -1) }
        add(to: actions, "P\(bank)…") { [weak self] in self?.saveDocument(bank: bank) }
        presentMenu(actions)
    }

    private func saveDocument(bank: Int32) {
        guard !loading else { return }
        player.exportPrograms(bank: bank) { [weak self] text in
            guard let self else { return }
            guard let text else { showUnconfirmedLine(); return }
            let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            exportDirectory = directory
            do {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
                let name = bank < 0 ? "programs.bas" : "P\(bank).bas"
                let file = directory.appendingPathComponent(name)
                try text.write(to: file, atomically: true, encoding: .utf8)
                let picker = UIDocumentPickerViewController(forExporting: [file], asCopy: true)
                picker.delegate = self
                present(picker, animated: true)
            } catch {
                clearExport()
                showError(playerText("ファイルを保存できませんでした。", "Could not save the program file."))
            }
        }
    }

    private func showUnconfirmedLine() {
        showError(playerText("EXEで編集中の行を確定してから保存してください。", "Confirm the edited line with EXE before saving."))
    }

    private func overwriteProgram() {
        guard !loading, let target = openProgram, let display else { return }
        let bank = target.bank < 0 ? -1 : display.bank
        player.exportPrograms(bank: bank) { [weak self] text in
            guard let self else { return }
            guard let text else { showUnconfirmedLine(); return }
            if bank == target.bank && !text.isEmpty {
                writeProgram(target, bank: bank, confirmed: text)
                return
            }
            let name = target.url.lastPathComponent
            var message = playerText("P\(bank) の内容で「\(name)」を上書きしますか？",
                                     "Replace \(name) with the contents of P\(bank)?")
            if text.isEmpty {
                message += "\n" + playerText("上書きするとファイルは空になります。", "Saving will make the file empty.")
            }
            let alert = UIAlertController(title: playerText("上書き保存の確認", "Confirm Save"), message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: playerText("キャンセル", "Cancel"), style: .cancel))
            alert.addAction(UIAlertAction(title: playerText("上書き保存", "Save"), style: .destructive) { [weak self] _ in
                self?.writeProgram(target, bank: bank, confirmed: text)
            })
            present(alert, animated: true)
        }
    }

    private func writeProgram(_ target: OpenProgram, bank: Int32, confirmed: String) {
        guard !loading else { return }
        loading = true
        player.exportPrograms(bank: bank) { [weak self] text in
            guard let self else { return }
            guard let text else { loading = false; showUnconfirmedLine(); return }
            guard text == confirmed, openProgram?.url == target.url, openProgram?.text == target.text else {
                loading = false
                showError(playerText("保存対象が変わりました。もう一度保存してください。", "The save contents changed. Try saving again."))
                return
            }
            Task {
                defer { self.loading = false }
                do {
                    try await Task.detached {
                        try Self.writeSource(text, to: target.url, replacing: target.text)
                    }.value
                    self.openProgram?.text = text
                } catch {
                    self.showError(error.localizedDescription)
                }
            }
        }
    }

    nonisolated private static func writeSource(_ text: String, to url: URL, replacing original: String) throws {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        let coordinator = NSFileCoordinator()
        var coordinationError: NSError?
        var writeError: Error?
        coordinator.coordinate(writingItemAt: url, options: .forReplacing, error: &coordinationError) { destination in
            do {
                guard try readSourceContents(destination).utf8.elementsEqual(original.utf8) else {
                    throw CocoaError(.fileWriteFileExists)
                }
                try text.write(to: destination, atomically: true, encoding: .utf8)
            } catch { writeError = error }
        }
        if let error = coordinationError { throw error }
        if let error = writeError { throw error }
    }

    private func pickCassette(name: String, data: String?) {
        guard presentedViewController == nil else {
            player.completeCassetteFile(base64: nil)
            return
        }
        let picker: UIDocumentPickerViewController
        if let data, let wave = Data(base64Encoded: data) {
            let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            exportDirectory = directory
            do {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
                let safeName = name.replacingOccurrences(of: "/", with: "_")
                let file = directory.appendingPathComponent(safeName + ".wav")
                try wave.write(to: file, options: .atomic)
                picker = UIDocumentPickerViewController(forExporting: [file], asCopy: true)
            } catch {
                clearExport()
                player.completeCassetteFile(base64: nil)
                showError(error.localizedDescription)
                return
            }
        } else {
            picker = UIDocumentPickerViewController(forOpeningContentTypes: [.wav], asCopy: true)
        }
        cassettePicker = picker
        picker.delegate = self
        present(picker, animated: true)
    }

    private func clearExport() {
        if let directory = exportDirectory {
            try? FileManager.default.removeItem(at: directory)
            exportDirectory = nil
        }
    }

    private func finishCassettePicker(_ controller: UIDocumentPickerViewController, data: String?) {
        afterDismissal(controller) { [weak self] in self?.player.completeCassetteFile(base64: data) }
    }

    private func afterDismissal(_ controller: UIViewController, then complete: @escaping () -> Void) {
        if controller.isBeingDismissed, let transition = controller.transitionCoordinator,
           transition.animate(alongsideTransition: nil, completion: { _ in complete() }) {
            return
        }
        if controller.presentingViewController != nil {
            controller.dismiss(animated: true, completion: complete)
        } else {
            complete()
        }
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        if controller === wavePlaybackPicker {
            wavePlaybackPicker = nil
            if let url = urls.first {
                afterDismissal(controller) { [weak self] in self?.showWavePlayback(url) }
            }
            return
        }
        if controller === cassettePicker {
            cassettePicker = nil
            if exportDirectory != nil {
                clearExport()
                finishCassettePicker(controller, data: "")
            } else if let url = urls.first {
                do {
                    let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize
                    guard let size, size <= 64 * 1024 * 1024 else {
                        throw CocoaError(.fileReadTooLarge)
                    }
                    finishCassettePicker(controller, data: try Data(contentsOf: url).base64EncodedString())
                } catch {
                    finishCassettePicker(controller, data: nil)
                    showError(error.localizedDescription)
                }
            } else {
                finishCassettePicker(controller, data: nil)
            }
            return
        }
        if exportDirectory != nil { clearExport() }
        else if let url = urls.first {
            afterDismissal(controller) { [weak self] in self?.readProgram(url) }
        }
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        if controller === wavePlaybackPicker {
            wavePlaybackPicker = nil
            return
        }
        if controller === cassettePicker {
            cassettePicker = nil
            finishCassettePicker(controller, data: nil)
        }
        clearExport()
    }

    private func readProgram(_ url: URL) {
        guard !loading, let display, !display.running else { return }
        let bank = display.bank
        loading = true
        Task { [weak self] in
            guard let self else { return }
            do {
                let text = try await Task.detached { try Self.readSource(url) }.value
                player.prepareProgramOpen(text: text, bank: bank) { [weak self] prepared in
                    guard let self else { return }
                    loading = false
                    guard let prepared else {
                        showError(playerText("ファイルを読み込めませんでした。", "Could not read the program file."))
                        return
                    }
                    let message = prepared.bank < 0
                        ? playerText("全バンクを置き換えます。ファイルにないバンクは空になります。",
                                     "Replace all banks? Banks missing from the file will be cleared.")
                        : playerText("P\(bank) の内容を置き換えますか？", "Replace the contents of P\(bank)?")
                    let alert = UIAlertController(title: playerText("読み込み範囲の確認", "Confirm Load Scope"),
                                                  message: message, preferredStyle: .alert)
                    alert.addAction(UIAlertAction(title: playerText("キャンセル", "Cancel"), style: .cancel))
                    alert.addAction(UIAlertAction(title: playerText("開く", "Open"), style: .default) { [weak self] _ in
                        guard let self else { return }
                        loading = true
                        player.openProgram(prepared: prepared, name: url.lastPathComponent) { [weak self] accepted in
                            guard let self else { return }
                            loading = false
                            if accepted.boolValue { openProgram = OpenProgram(url: url, bank: prepared.bank, text: text) }
                            else { showError(playerText("読み込めませんでした。", "Could not load the program.")) }
                        }
                    })
                    present(alert, animated: true)
                }
            } catch {
                loading = false
                showError(error.localizedDescription)
            }
        }
    }

    nonisolated private static func readSource(_ url: URL) throws -> String {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        let coordinator = NSFileCoordinator()
        var coordinationError: NSError?
        var result: Result<String, Error>?
        coordinator.coordinate(readingItemAt: url, options: [], error: &coordinationError) { source in
            result = Result { try readSourceContents(source) }
        }
        if let error = coordinationError { throw error }
        guard let result else { throw CocoaError(.fileReadUnknown) }
        return try result.get()
    }

    nonisolated private static func readSourceContents(_ url: URL) throws -> String {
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

    private func showError(_ message: String) {
        guard presentedViewController == nil else { return }
        let alert = UIAlertController(title: playerText("エラー", "Error"), message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default))
        present(alert, animated: true)
    }
}

private final class WavePlaybackDialog: UIViewController {
    private let filename: String
    private let progress = UIProgressView(progressViewStyle: .default)
    private let time = UILabel()
    private let playButton = UIButton(type: .system)
    var onPlay: (() -> Void)?
    var onStop: (() -> Void)?

    init(filename: String) {
        self.filename = filename
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .formSheet
        preferredContentSize = CGSize(width: 380, height: 240)
        isModalInPresentation = true
    }

    required init?(coder: NSCoder) { nil }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        let title = UILabel()
        title.font = .preferredFont(forTextStyle: .headline)
        title.text = playerText("WAV再生", "WAV Playback")
        let file = UILabel()
        file.text = filename
        file.lineBreakMode = .byTruncatingMiddle
        let warning = UILabel()
        warning.numberOfLines = 0
        warning.text = playerText("大音量にご注意ください。", "Caution: playback may be loud.")
        warning.textColor = .secondaryLabel
        progress.accessibilityLabel = playerText("再生の進捗", "Playback Progress")
        time.font = .monospacedDigitSystemFont(ofSize: 15, weight: .regular)
        playButton.setTitle(playerText("再生", "Play"), for: .normal)
        playButton.addAction(UIAction { [weak self] _ in self?.onPlay?() }, for: .touchUpInside)
        let stop = UIButton(type: .system)
        stop.setTitle(playerText("停止", "Stop"), for: .normal)
        stop.addAction(UIAction { [weak self] _ in self?.onStop?() }, for: .touchUpInside)
        let buttons = UIStackView(arrangedSubviews: [playButton, stop])
        buttons.distribution = .fillEqually
        let content = UIStackView(arrangedSubviews: [title, file, warning, progress, time, buttons])
        content.axis = .vertical
        content.spacing = 10
        content.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(content)
        let safe = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            content.leadingAnchor.constraint(equalTo: safe.leadingAnchor, constant: 24),
            content.trailingAnchor.constraint(equalTo: safe.trailingAnchor, constant: -24),
            content.centerYAnchor.constraint(equalTo: safe.centerYAnchor),
            buttons.heightAnchor.constraint(greaterThanOrEqualToConstant: 44),
        ])
        update(elapsed: 0, total: 0)
    }

    func setPlayEnabled(_ enabled: Bool) {
        playButton.isEnabled = enabled
    }

    func update(elapsed: TimeInterval, total: TimeInterval) {
        func timestamp(_ value: TimeInterval) -> String {
            let seconds = Int(max(0, value))
            return String(format: "%d:%02d", seconds / 60, seconds % 60)
        }
        let fraction = total > 0 ? max(0, min(elapsed / total, 1)) : 0
        let duration = total > 0 ? timestamp(total) : "--:--"
        progress.progress = Float(fraction)
        time.text = "\(timestamp(elapsed)) / \(duration) (\(Int(fraction * 100))%)"
    }
}

private final class ProgramQrScanner: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    private enum CameraError: Error { case unavailable }
    private let capture = AVCaptureSession()
    private let cameraQueue = DispatchQueue(label: "org.digihori.pb.qr-camera")
    private let received: (String) -> Void
    private lazy var preview = AVCaptureVideoPreviewLayer(session: capture)
    private let closeButton = UIButton(type: .system)
    private var finished = false

    init(received: @escaping (String) -> Void) throws {
        self.received = received
        super.init(nibName: nil, bundle: nil)
        guard let device = AVCaptureDevice.default(for: .video) else { throw CameraError.unavailable }
        let input = try AVCaptureDeviceInput(device: device)
        let output = AVCaptureMetadataOutput()
        guard capture.canAddInput(input) else { throw CameraError.unavailable }
        capture.addInput(input)
        guard capture.canAddOutput(output) else { throw CameraError.unavailable }
        capture.addOutput(output)
        guard output.availableMetadataObjectTypes.contains(.qr) else { throw CameraError.unavailable }
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Storyboard initialization is unsupported") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)
        closeButton.setTitle(playerText("キャンセル", "Cancel"), for: .normal)
        closeButton.backgroundColor = .systemBackground
        closeButton.layer.cornerRadius = 8
        closeButton.addAction(UIAction { [weak self] _ in self?.finish(nil) }, for: .touchUpInside)
        view.addSubview(closeButton)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview.frame = view.bounds
        if let connection = preview.connection, connection.isVideoOrientationSupported,
           let orientation = view.window?.windowScene?.effectiveGeometry.interfaceOrientation {
            connection.videoOrientation = orientation == .landscapeLeft ? .landscapeLeft : .landscapeRight
        }
        let safe = view.safeAreaLayoutGuide.layoutFrame
        closeButton.frame = CGRect(x: safe.minX + 12, y: safe.minY + 12, width: 104, height: 44)
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        cameraQueue.async { [capture] in capture.startRunning() }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        cameraQueue.async { [capture] in capture.stopRunning() }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject],
                        from connection: AVCaptureConnection) {
        if let code = metadataObjects.compactMap({ ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }).first {
            finish(code)
        }
    }

    private func finish(_ payload: String?) {
        guard !finished else { return }
        finished = true
        dismiss(animated: true) { [received] in
            if let payload { received(payload) }
        }
    }
}
