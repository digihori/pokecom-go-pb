import XCTest

final class PlayerFlowTests: XCTestCase {
    @MainActor
    func testMemorySelectorUpdatesWrtIndicatorAndPersists() throws {
        let app = XCUIApplication()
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
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "標準メモリ（544ステップ）")).firstMatch.tap()
        selectMode("1")
        expectLabel(NSPredicate(format: "label CONTAINS %@", "残り"))
        let start = try XCTUnwrap(lcd.label.split(separator: " ").first { $0.hasPrefix("残り") }
            .flatMap { Int($0.dropFirst(2)) })
        let expanded = "残り\(start + 1024) ステップ"
        app.buttons["メニュー"].tap()
        app.buttons["拡張メモリ（1568ステップ）"].tap()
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
    func testSoftKeysSampleInputAndSavedSkin() {
        let app = XCUIApplication()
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

        menu("サンプル読込")
        expectLCD("READY P0")
        menu("RUN")
        expectLCD("READY")
        key("EXE")
        expectLCD("?")
        key("7")
        expectLCD("7")
        key("EXE")
        expectLCD(" 14")
        key("EXE")

        menu("FX-700P スキンに切替")
        XCTAssertTrue(app.buttons["key-FUNCTION"].waitForExistence(timeout: 5))
        key("FUNCTION")
        app.terminate()
        app.launch()
        expectLCD("READY P0")
        XCTAssertTrue(app.buttons["key-FUNCTION"].waitForExistence(timeout: 5))
        menu("RUN")
        expectLCD("READY")
    }
}
