import XCTest

final class PlayerFlowTests: XCTestCase {
    @MainActor
    func testBasicModeChangesThenPrintAndSurvivesRelaunch() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ja)"]
        app.launchEnvironment["PB_PLAYER_PREFERENCES_SUITE"] = "PlayerBasicModeTests.\(UUID().uuidString)"
        app.launch()
        let lcd = app.descendants(matching: .any)["LCD"]

        func keys(_ ids: [String]) {
            for id in ids { app.buttons["key-\(id)"].tap() }
        }
        func chooseMode(_ name: String) {
            app.buttons["メニュー"].tap()
            app.buttons["設定"].tap()
            XCTAssertTrue(app.staticTexts["BASIC動作モード"].waitForExistence(timeout: 5))
            let option = app.buttons[name]
            XCTAssertTrue(option.waitForExistence(timeout: 5), app.debugDescription)
            option.tap()
        }
        func runAndExpect(_ value: String, line: UInt = #line) {
            keys(["SHIFT", "0"])
            let predicate = NSPredicate(format: "label == %@", "LCD \(value)")
            let expectation = XCTNSPredicateExpectation(predicate: predicate, object: lcd)
            XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 5), .completed, lcd.label, line: line)
        }

        chooseMode("V1＋V2拡張（既定）")
        keys(["MODE", "1", "1", "0", "SHIFT", "J", "1", "SHIFT", "K", "SHIFT", "L", "7", "EXE", "MODE", "0"])
        runAndExpect(" 7")
        keys(["EXE"])

        chooseMode("V1準拠（PB-100）")
        runAndExpect("ERR2 P0-10")
        app.terminate()
        app.launch()
        runAndExpect("ERR2 P0-10")
        let dismissError = app.alerts.buttons["OK"]
        if dismissError.waitForExistence(timeout: 2) { dismissError.tap() }

        chooseMode("V2準拠（PB-110）")
        runAndExpect(" 7")
    }

    @MainActor
    func testCassetteModelPersistsIndependentlyOfBasicMode() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ja)"]
        app.launchEnvironment["PB_PLAYER_PREFERENCES_SUITE"] = "PlayerCassetteModelTests.\(UUID().uuidString)"
        app.launch()

        func openSettings() {
            let menu = app.buttons["メニュー"]
            XCTAssertTrue(menu.waitForExistence(timeout: 5))
            menu.tap()
            app.buttons["設定"].tap()
        }
        func setting(_ label: String) -> XCUIElement {
            let choice = app.buttons[label]
            XCTAssertTrue(choice.waitForExistence(timeout: 5))
            if !choice.isHittable { app.scrollViews.firstMatch.swipeUp() }
            XCTAssertTrue(choice.isHittable, app.debugDescription)
            return choice
        }

        openSettings()
        setting("V1準拠（PB-100）").tap()
        openSettings()
        setting("カセット変換の機種").tap()
        setting("PB-110").tap()
        XCTAssertTrue(app.buttons["メニュー"].waitForExistence(timeout: 5))
        app.terminate()
        app.launch()
        openSettings()
        XCTAssertTrue(setting("V1準拠（PB-100）").isSelected)
        setting("カセット変換の機種").tap()
        XCTAssertTrue(setting("PB-110").isSelected)
    }

    @MainActor
    func testMemorySelectorUpdatesWrtIndicatorAndPersists() throws {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ja)"]
        app.launchEnvironment["PB_PLAYER_PREFERENCES_SUITE"] = "PlayerMemoryTests.\(UUID().uuidString)"
        app.launch()
        let lcd = app.descendants(matching: .any)["LCD"]
        func selectMode(_ digit: String) {
            app.buttons["key-MODE"].tap()
            app.buttons["key-\(digit)"].tap()
        }
        func expectLabel(_ predicate: NSPredicate, line: UInt = #line) {
            let expectation = XCTNSPredicateExpectation(predicate: predicate, object: lcd)
            let result = XCTWaiter.wait(for: [expectation], timeout: 5)
            XCTAssertEqual(result, .completed, "LCD label: \(lcd.label)", line: line)
        }

        app.buttons["メニュー"].tap()
        app.buttons["設定"].tap()
        tapSetting("メモリ設定", in: app)
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "標準（544ステップ）")).firstMatch.tap()
        selectMode("1")
        expectLabel(NSPredicate(format: "label CONTAINS %@", "残り"))
        let start = try XCTUnwrap(lcd.label.split(separator: " ").first { $0.hasPrefix("残り") }
            .flatMap { Int($0.dropFirst(2)) })
        let expanded = "残り\(start + 1024) ステップ"
        app.buttons["メニュー"].tap()
        app.buttons["設定"].tap()
        tapSetting("メモリ設定", in: app)
        app.buttons["拡張（1568ステップ）"].tap()
        expectLabel(NSPredicate(format: "label CONTAINS %@", expanded))
        selectMode("0")
        expectLabel(NSPredicate(format: "label == %@", "LCD READY P0"))
        app.terminate()
        app.launch()
        selectMode("1")
        expectLabel(NSPredicate(format: "label CONTAINS %@", expanded))
    }

    @MainActor
    func testLandscapeRotationMovesCameraClearance() {
        let app = XCUIApplication()
        let device = XCUIDevice.shared
        device.orientation = .landscapeLeft
        defer { device.orientation = .landscapeLeft }
        app.launch()

        let leftKey = app.buttons["key-Q"]
        let rightKey = app.buttons["key-DIV"]
        XCTAssertTrue(leftKey.waitForExistence(timeout: 5))
        XCTAssertTrue(leftKey.isHittable)
        XCTAssertTrue(rightKey.isHittable)
        let leftFrame = leftKey.frame

        device.orientation = .landscapeRight
        let moved = NSPredicate { _, _ in abs(leftKey.frame.minX - leftFrame.minX) > 20 }
        let expectation = XCTNSPredicateExpectation(predicate: moved, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 5), .completed)
        XCTAssertTrue(leftKey.isHittable)
        XCTAssertTrue(rightKey.isHittable)
        XCTAssertEqual(leftKey.frame.width, leftFrame.width, accuracy: 2)
    }

    @MainActor
    func testSoftKeysProgramInputAndSavedSkin() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(ja)"]
        app.launchEnvironment["PB_PLAYER_PREFERENCES_SUITE"] = "PlayerFlowTests.\(UUID().uuidString)"
        app.launch()
        let lcd = app.descendants(matching: .any)["LCD"]
        func expectLCD(_ text: String, file: StaticString = #filePath, line: UInt = #line) {
            let value = NSPredicate(format: "label == %@", "LCD \(text)")
            let expectation = XCTNSPredicateExpectation(predicate: value, object: lcd)
            XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 8), .completed, "LCD did not show \(text)", file: file, line: line)
        }
        func key(_ id: String) {
            let button = app.buttons["key-\(id)"]
            XCTAssertTrue(button.waitForExistence(timeout: 5))
            button.tap()
        }
        func menu(_ title: String) {
            app.buttons["メニュー"].tap()
            let item = app.buttons[title]
            XCTAssertTrue(item.waitForExistence(timeout: 5))
            item.tap()
        }

        expectLCD("READY P0")
        for id in ["2", "PLS", "3", "EXE"] { key(id) }
        expectLCD("5")

        for id in ["MODE", "1", "1", "0", "SHIFT", "M", "A", "EXE",
                   "2", "0", "SHIFT", "L", "A", "MLT", "2", "EXE", "MODE", "0"] { key(id) }
        expectLCD("READY P0")
        key("SHIFT")
        key("0")
        expectLCD("?")
        key("7")
        expectLCD("7")
        key("EXE")
        expectLCD(" 14")
        key("EXE")

        menu("設定")
        tapSetting("スキン切替", in: app)
        app.buttons["FX-700P"].tap()
        XCTAssertTrue(app.buttons["key-FUNCTION"].waitForExistence(timeout: 5))
        key("FUNCTION")
        app.terminate()
        app.launch()
        expectLCD("READY P0")
        XCTAssertTrue(app.buttons["key-FUNCTION"].waitForExistence(timeout: 5))
        key("SHIFT")
        key("0")
        expectLCD("?")
    }
    private func tapSetting(_ label: String, in app: XCUIApplication) {
        let option = app.buttons[label]
        XCTAssertTrue(option.waitForExistence(timeout: 5))
        if !option.isHittable { app.scrollViews.firstMatch.swipeUp() }
        XCTAssertTrue(option.isHittable)
        option.tap()
    }

}
