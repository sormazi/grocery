import XCTest

final class GroceryUITests: XCTestCase {
    private let server = "http://127.0.0.1:8787"
    private let member = "10000000-0000-4000-8000-000000000001"
    private let other = "10000000-0000-4000-8000-000000000002"
    private let shared = "20000000-0000-4000-8000-000000000001"
    private let joinCode = "30000000-0000-4000-8000-000000001001"

    override func setUp() {
        super.setUp()
        continueAfterFailure = false
    }

    // MARK: - Server helpers

    @discardableResult
    private func call(_ path: String, body: [String: Any]? = nil) -> [String: Any] {
        var request = URLRequest(url: URL(string: server + path)!)
        request.timeoutInterval = 10
        if let body {
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try? JSONSerialization.data(withJSONObject: body)
        }
        let done = DispatchSemaphore(value: 0)
        var result: [String: Any] = [:]
        URLSession.shared.dataTask(with: request) { data, _, _ in
            if let data,
               let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                result = object
            }
            done.signal()
        }.resume()
        _ = done.wait(timeout: .now() + 15)
        return result
    }

    private func resetServer(changes: [[String: Any]] = [], extra: [String: Any] = [:]) {
        var options: [String: Any] = ["changes": changes]
        for (key, value) in extra { options[key] = value }
        call("/test/reset", body: options)
        call("/test/down", body: ["down": false])
    }

    private func serverState() -> [String: Any] {
        call("/test/state")
    }

    private func waitUntil(_ timeout: TimeInterval = 15, _ check: () -> Bool) -> Bool {
        let end = Date().addingTimeInterval(timeout)
        while Date() < end {
            if check() { return true }
            Thread.sleep(forTimeInterval: 0.25)
        }
        return check()
    }

    private func launch(signedIn: Bool = true, extra: [String: String] = [:],
                        changes: [[String: Any]] = [], serverExtra: [String: Any] = [:]) -> XCUIApplication {
        resetServer(changes: changes, extra: serverExtra)
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        var environment = [
            "GROCERY_TEST_SERVER": server,
            "GROCERY_TEST_RESET": "1",
            "GROCERY_UI_TEST": "1"
        ]
        if signedIn { environment["GROCERY_TEST_UID"] = member }
        for (key, value) in extra { environment[key] = value }
        app.launchEnvironment = environment
        app.launch()
        return app
    }

    // MARK: - Screen helpers

    private func header(_ app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'change or edit lists'")).firstMatch
    }

    private func waitForHeader(_ app: XCUIApplication, contains text: String, timeout: TimeInterval = 15) {
        let found = app.buttons.matching(NSPredicate(
            format: "label CONTAINS 'change or edit lists' AND label CONTAINS %@", text)).firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: timeout), "header with '\(text)' did not appear")
    }

    private func waitGone(_ element: XCUIElement, timeout: TimeInterval = 10) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: element)
        return XCTWaiter().wait(for: [expectation], timeout: timeout) == .completed
    }

    private func closeLists(_ app: XCUIApplication) {
        let head = header(app)
        XCTAssertTrue(head.waitForExistence(timeout: 10))
        head.tap()
        let done = app.buttons["done"].firstMatch
        XCTAssertTrue(done.waitForExistence(timeout: 10))
        done.tap()
        XCTAssertTrue(waitGone(done, timeout: 10), "lists sheet did not close")
    }

    private func add(_ app: XCUIApplication, _ name: String) {
        let field = app.textFields["Add an item"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText(name)
        let plus = app.buttons["Add item"]
        XCTAssertTrue(plus.waitForExistence(timeout: 5))
        plus.tap()
    }

    private func replaceText(_ field: XCUIElement, with text: String) {
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 32))
        field.typeText(text)
    }

    private func tapAfterScroll(_ app: XCUIApplication, _ element: XCUIElement, swipes: Int = 8) {
        XCTAssertTrue(element.waitForExistence(timeout: 10), "\(element) did not appear")
        var count = 0
        while !element.isHittable && count < swipes {
            app.swipeUp()
            count += 1
        }
        XCTAssertTrue(element.isHittable, "\(element) could not be reached")
        element.tap()
    }

    private func directoryName(_ state: [String: Any]) -> String? {
        let lists = state["lists"] as? [String: Any]
        let entry = lists?[shared] as? [String: Any]
        return entry?["name"] as? String
    }

    private func memberIds(_ state: [String: Any], house: String) -> [String] {
        let members = state["members"] as? [String: Any]
        return members?[house] as? [String] ?? []
    }

    // MARK: - Tests

    func testSignInWithCode() {
        let app = launch(signedIn: false)
        let head = header(app)
        XCTAssertTrue(head.waitForExistence(timeout: 10))
        head.tap()
        let signIn = app.buttons["> sign in"]
        XCTAssertTrue(signIn.waitForExistence(timeout: 10))
        signIn.tap()

        let email = app.textFields["Email"]
        XCTAssertTrue(email.waitForExistence(timeout: 10))
        email.tap()
        email.typeText("sam@example.com")
        let send = app.buttons["send code"]
        XCTAssertTrue(send.waitForExistence(timeout: 5))
        send.tap()

        let code = app.textFields["Code"]
        XCTAssertTrue(code.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["code sent to sam@example.com"].waitForExistence(timeout: 5))
        code.tap()
        code.typeText("123456")
        let signInButton = app.buttons["sign in"]
        if signInButton.waitForExistence(timeout: 2), signInButton.isEnabled {
            signInButton.tap()
        }
        XCTAssertTrue(app.buttons["> account"].waitForExistence(timeout: 15), "account row did not appear after sign in")
        let sharedRow = app.buttons.matching(NSPredicate(format: "label CONTAINS 'shared · weekend trip'")).firstMatch
        XCTAssertTrue(sharedRow.waitForExistence(timeout: 10), "shared list did not appear after sign in")
    }

    func testJoinFromPastedLink() {
        let app = launch()
        waitForHeader(app, contains: "weekend trip")
        header(app).tap()
        let joinWithCode = app.buttons["> join with code"]
        XCTAssertTrue(joinWithCode.waitForExistence(timeout: 10))
        joinWithCode.tap()
        let link = app.textFields["Invite link or code"]
        XCTAssertTrue(link.waitForExistence(timeout: 10))
        link.tap()
        link.typeText("grocerylist://join/\(joinCode)")
        let proceed = app.buttons["> continue"]
        XCTAssertTrue(proceed.waitForExistence(timeout: 5))
        proceed.tap()

        let invited = app.descendants(matching: .any).matching(
            NSPredicate(format: "label CONTAINS 'maya invited you to'")).firstMatch
        XCTAssertTrue(invited.waitForExistence(timeout: 10), "invite screen did not appear")
        let join = app.buttons["join"]
        XCTAssertTrue(join.waitForExistence(timeout: 10))
        join.tap()
        waitForHeader(app, contains: "party list", timeout: 15)
        let state = serverState()
        XCTAssertEqual(state["active"] as? String, joinCode)
        XCTAssertTrue(memberIds(state, house: joinCode).contains(member))
    }

    func testAddCheckDoneAndUndo() {
        let app = launch()
        waitForHeader(app, contains: "weekend trip")
        add(app, "milk")
        XCTAssertTrue(app.buttons["Edit milk"].waitForExistence(timeout: 10))

        closeLists(app)
        let undoAdd = app.buttons["undo add"]
        XCTAssertTrue(undoAdd.waitForExistence(timeout: 5))
        undoAdd.tap()
        XCTAssertTrue(waitGone(app.buttons["Edit milk"], timeout: 10), "undo add did not remove milk")

        add(app, "milk")
        XCTAssertTrue(app.buttons["Edit milk"].waitForExistence(timeout: 10))
        closeLists(app)

        let check = app.buttons["Check milk"]
        XCTAssertTrue(check.waitForExistence(timeout: 10))
        check.tap()
        let doneShopping = app.buttons["done shopping"]
        XCTAssertTrue(doneShopping.waitForExistence(timeout: 10))
        doneShopping.tap()
        let undoPurchase = app.buttons["Undo purchases"]
        XCTAssertTrue(undoPurchase.waitForExistence(timeout: 10))
        undoPurchase.tap()
        let purchased = app.buttons["> purchased (1)"]
        XCTAssertTrue(purchased.waitForExistence(timeout: 10), "milk did not come back after undo purchase")
        waitForHeader(app, contains: "0 open", timeout: 10)
        XCTAssertTrue(waitGone(undoPurchase, timeout: 10), "undo purchase stayed after undo")
    }

    func testClaimAndRelease() {
        let app = launch()
        waitForHeader(app, contains: "weekend trip")
        add(app, "wine")
        XCTAssertTrue(app.buttons["Edit wine"].waitForExistence(timeout: 10))
        closeLists(app)

        app.buttons["Edit wine"].tap()
        let claim = app.buttons["i'll get this"]
        XCTAssertTrue(claim.waitForExistence(timeout: 10))
        claim.tap()
        let claimed = app.buttons["Edit wine, you're getting it"]
        XCTAssertTrue(claimed.waitForExistence(timeout: 10), "claim did not show on the row")

        claimed.tap()
        XCTAssertTrue(app.staticTexts["you're getting this."].waitForExistence(timeout: 10))
        let release = app.buttons["i can't get this"]
        XCTAssertTrue(release.waitForExistence(timeout: 5))
        release.tap()
        XCTAssertTrue(app.buttons["Edit wine"].waitForExistence(timeout: 10), "release did not clear the claim")
    }

    func testRenameList() {
        let app = launch()
        waitForHeader(app, contains: "weekend trip")
        header(app).tap()
        tapAfterScroll(app, app.buttons["> list settings"])
        let name = app.textFields["List name"]
        replaceText(name, with: "trip")
        let save = app.buttons["save"]
        tapAfterScroll(app, save)

        XCTAssertTrue(waitUntil(10) { self.directoryName(self.serverState()) == "trip" }, "rename did not reach the server")
        let renamedRow = app.buttons.matching(NSPredicate(format: "label CONTAINS 'shared · trip'")).firstMatch
        XCTAssertTrue(renamedRow.waitForExistence(timeout: 10), "renamed list did not show")
    }

    func testLeaveList() {
        let app = launch(serverExtra: ["owner": other])
        waitForHeader(app, contains: "weekend trip")
        header(app).tap()
        tapAfterScroll(app, app.buttons["> list settings"])
        XCTAssertTrue(app.staticTexts["only the owner can rename this list."].waitForExistence(timeout: 10))
        tapAfterScroll(app, app.buttons["> leave list"])
        let alert = app.alerts["leave list?"]
        XCTAssertTrue(alert.waitForExistence(timeout: 10))
        alert.buttons["leave"].tap()

        XCTAssertTrue(waitUntil(10) { !self.memberIds(self.serverState(), house: self.shared).contains(self.member) },
                      "leave did not reach the server")
        let personal = app.descendants(matching: .any).matching(
            NSPredicate(format: "label CONTAINS 'personal list'")).firstMatch
        XCTAssertTrue(personal.waitForExistence(timeout: 10), "app did not go back to the personal list")
    }

    func testOfflineChangeGoesOutOnce() {
        let app = launch()
        waitForHeader(app, contains: "weekend trip")
        XCTAssertTrue(waitUntil(10) { (self.serverState()["sync_requests"] as? Int ?? 0) >= 1 }, "initial sync did not happen")

        call("/test/down", body: ["down": true])
        add(app, "bread")
        XCTAssertTrue(app.buttons["Edit bread"].waitForExistence(timeout: 10))
        let offline = app.staticTexts["offline · changes go out when you're back online."]
        XCTAssertTrue(offline.waitForExistence(timeout: 15), "offline line did not appear")
        XCTAssertEqual((serverState()["ops_received"] as? [[String: Any]] ?? []).count, 0)

        call("/test/down", body: ["down": false])
        XCTAssertTrue(waitGone(offline, timeout: 25), "offline line did not clear when the server came back")
        XCTAssertTrue(waitUntil(10) {
            let ops = self.serverState()["ops_received"] as? [[String: Any]] ?? []
            return ops.count == 1 && self.opAdds(ops[0], name: "bread")
        }, "the offline change did not go out exactly once")
        XCTAssertTrue(app.buttons["Edit bread"].exists)
    }

    private func opAdds(_ op: [String: Any], name: String) -> Bool {
        guard let rows = op["rows"] as? [[String: Any]] else { return false }
        return rows.contains { row in
            (row["name"] as? String) == name && (row["action"] as? String ?? "add") == "add"
        }
    }
}
