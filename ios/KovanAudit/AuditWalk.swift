import XCTest

/// Walks through the sample hive and lets Apple's own audit look at each page: names, contrast, the size of what is touched, cut
/// words, letters that do not grow. It collects and does not stop at the first find: a person reads the list (scripts/audit-ios.sh).
/// It answers no question of a real agent; the sample has none.
@MainActor
final class AuditWalk: XCTestCase {
    private var app: XCUIApplication!
    private var pass = ""
    private var notReached: [String] = []
    private var looked = 0

    override func setUp() { continueAfterFailure = true }

    func testOrdinaryLetters() throws { try walk("ordinary", size: "UICTContentSizeCategoryL") }
    func testLargestLetters() throws { try walk("largest", size: "UICTContentSizeCategoryAccessibilityXXXL") }
    func testTurkishByDay() throws { try walk("turkish day", size: "UICTContentSizeCategoryL", turkish: true, look: "day") }
    func testTurkishByDayLargest() throws { try walk("turkish day largest", size: "UICTContentSizeCategoryAccessibilityXXXL", turkish: true, look: "day") }

    // What lies one tap further.
    func testFurther() throws { try walkFurther("further", size: "UICTContentSizeCategoryL") }
    func testFurtherLargest() throws { try walkFurther("further largest", size: "UICTContentSizeCategoryAccessibilityXXXL") }
    func testFurtherTurkishByDay() throws { try walkFurther("further turkish day", size: "UICTContentSizeCategoryL", turkish: true, look: "day") }
    func testFurtherTurkishByDayLargest() throws { try walkFurther("further turkish day largest", size: "UICTContentSizeCategoryAccessibilityXXXL", turkish: true, look: "day") }

    // What only a paired phone has. AUDIT_PAIRED names an app that is paired with a computer of trial; without it these are left out.
    func testPaired() throws { try walkPaired("paired", size: "UICTContentSizeCategoryL") }
    func testPairedLargest() throws { try walkPaired("paired largest", size: "UICTContentSizeCategoryAccessibilityXXXL") }
    func testPairedTurkishByDay() throws { try walkPaired("paired turkish day", size: "UICTContentSizeCategoryL", turkish: true, look: "day") }
    func testPairedTurkishByDayLargest() throws { try walkPaired("paired turkish day largest", size: "UICTContentSizeCategoryAccessibilityXXXL", turkish: true, look: "day") }

    /// What is touched on the way, as it is called in Turkish.
    private static let inTurkish = ["Look around without a computer": "Bilgisayar olmadan göz atın", "List": "Liste", "Talk": "Sohbet", "Search": "Ara", "Close": "Kapat", "Inbox": "Gelen",
                                    "Settings": "Ayarlar", "Music and sounds": "Müzik ve sesler", "Help": "Yardım", "Open source licences": "Açık kaynak lisansları",
                                    "More": "Daha fazla", "Changes in this folder": "Bu klasördeki değişiklikler", "Close this agent": "Bu ajanı kapat", "Keep her": "Açık kalsın", "New agent": "Yeni ajan", "Cancel": "İptal", "What happened": "Neler oldu", "What the bees say": "Arılar ne diyor", "The computer does not answer": "Bilgisayar yanıt vermiyor", "Connection details": "Bağlantı ayrıntıları", "Connection check": "Bağlantı kontrolü", "Computers": "Bilgisayarlar", "Tasks": "İşler", "New task": "Yeni iş", "Her commands": "Komutları", "Pair another computer": "Başka bir bilgisayar eşleştir", "Pair": "Eşleştir", "Not now": "Şimdi değil"]
    private var isTurkish = false
    private func said(_ text: String) -> String { isTurkish ? Self.inTurkish[text] ?? text : text }

    private func begin(_ name: String, _ size: String, _ turkish: Bool, _ appearance: String, in other: String? = nil) {
        (pass, isTurkish) = (name, turkish)
        app = other.map { XCUIApplication(bundleIdentifier: $0) } ?? XCUIApplication()
        app.launchArguments = ["-AppleLanguages", turkish ? "(tr)" : "(en)", "-AppleLocale", turkish ? "tr_TR" : "en_US", "-look.appearance", appearance, "-UIPreferredContentSizeCategoryName", size]
        app.launch()
    }

    private func end(atLeast pages: Int) {
        print("AUDIT-END\t\(pass)\t\(looked) pages\tnot reached: \(notReached.isEmpty ? "none" : notReached.joined(separator: ", "))")
        XCTAssertFalse(hasStopped, "somebody took the phone; the walk ended there")
        XCTAssertGreaterThanOrEqual(looked, pages, "the walk has seen next to nothing; not reached: \(notReached)")
    }

    /// A button or a row, by the beginning of its name.
    private func named(_ text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", said(text))).firstMatch
    }

    private func walkFurther(_ name: String, size: String, turkish: Bool = false, look appearance: String = "night") throws {
        begin(name, size, turkish, appearance)
        tap(app.buttons[said("Look around without a computer")], "the sample")
        if tap(named("New agent"), "new agent") { look("new agent"); tap(named("Cancel"), "cancel") }
        tap(app.buttons[said("List")], "list")
        if tap(app.buttons.matching(NSPredicate(format: "label CONTAINS 'release-notes'")).firstMatch, "an agent") {
            if tap(named("More"), "more"), tap(named("Changes in this folder"), "changes") {
                look("changes")
                if tap(app.cells.buttons.firstMatch, "a file") { look("changes of a file"); back() }
                close()
            }
            if tap(named("More"), "more again"), tap(named("Close this agent"), "close this agent") { look("closing an agent"); tap(named("Keep her"), "keep her") }
            back()
        }
        // Not at the one who asks: there the question comes first.
        if tap(app.buttons.matching(NSPredicate(format: "label CONTAINS 'test-runner'")).firstMatch, "one who asks nothing") {
            if tap(app.buttons[said("Talk")], "talk"), tap(named("Her commands"), "her commands") { look("her commands"); close() }
            back()
        }
        if tap(app.tabBars.buttons[said("Inbox")], "inbox"), tap(named("What happened"), "what happened") { look("what happened"); back() }
        if tap(app.tabBars.buttons[said("Settings")], "settings") {
            if tap(named("Music and sounds"), "sounds") {
                if tap(named("What the bees say"), "voices") { look("what the bees say"); back() }
                back()
            }
            if tap(named("Help"), "help"), tap(named("The computer does not answer"), "a topic") { look("help, a topic") }
        }
        end(atLeast: 5)
    }

    private func walkPaired(_ name: String, size: String, turkish: Bool = false, look appearance: String = "night") throws {
        guard let other = ProcessInfo.processInfo.environment["AUDIT_PAIRED"], !other.isEmpty else { throw XCTSkip("no app that is paired with a computer of trial") }
        begin(name, size, turkish, appearance, in: other)
        // A link of a computer of trial pairs the app first. Only for an app that is not paired yet, in a simulator for example.
        if !app.tabBars.buttons[said("Settings")].waitForExistence(timeout: 12), let link = ProcessInfo.processInfo.environment["AUDIT_LINK"].flatMap(URL.init(string:)) {
            app.open(link)
            if tap(named("Pair"), "pair") { _ = app.tabBars.buttons[said("Settings")].waitForExistence(timeout: 30) }
        }
        // Behind the first pairing the app asks whether it shall open for its owner alone. The walk could not pass that door.
        if app.buttons[said("Not now")].waitForExistence(timeout: 4) { app.buttons[said("Not now")].tap() }
        if tap(app.tabBars.buttons[said("Inbox")], "inbox"), tap(named("Tasks"), "tasks") {
            look("tasks")
            if tap(named("New task"), "new task") { look("new task"); tap(named("Cancel"), "cancel") }
            back()
        }
        if tap(app.tabBars.buttons[said("Settings")], "settings") {
            if tap(named("Computers"), "computers") {
                look("computers")
                if tap(named("Pair another computer"), "pair another") { look("pair another"); tap(named("Cancel"), "cancel") }
                back()
            }
            if tap(named("Connection details"), "connection details") {
                look("connection details")
                if tap(named("Connection check"), "connection check") { Thread.sleep(forTimeInterval: 6); look("connection check"); back() }
                back()
            }
        }
        end(atLeast: 5)
    }

    private func walk(_ name: String, size: String, turkish: Bool = false, look appearance: String = "night") throws {
        begin(name, size, turkish, appearance)
        if app.buttons[said("Look around without a computer")].waitForExistence(timeout: 20) {
            look("welcome")
            tap(app.buttons[said("Look around without a computer")], "the sample")
        }
        look("hive")
        tap(app.buttons[said("List")], "list")
        look("hive as a list")
        if tap(app.buttons.matching(NSPredicate(format: "label CONTAINS 'release-notes'")).firstMatch, "an agent") {
            for side in ["Terminal", "Talk"] where tap(app.buttons[said(side)], side) { look("agent, \(side)") }
            if tap(app.buttons[said("Search")].firstMatch, "search") { look("search"); close() }
            back()
        }
        if tap(app.tabBars.buttons[said("Inbox")], "inbox") { look("inbox") }
        if tap(app.tabBars.buttons[said("Settings")], "settings") {
            look("settings")
            if isOurs { app.swipeUp() }
            look("settings, the end")
            for page in ["Music and sounds", "Help", "Open source licences"] where tap(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", said(page))).firstMatch, page) {
                look(page)
                back()
            }
        }
        end(atLeast: 9)
    }

    /// The person has taken the phone: another app stands in front. Then nothing is touched any more, and no picture is taken of it.
    private var isOurs: Bool {
        if app.state == .runningForeground { return true }
        if !hasStopped { print("AUDIT-STOPPED\t\(pass)\tanother app is in front") }
        hasStopped = true
        return false
    }
    private var hasStopped = false

    /// A picture with nothing of another app in it: a message that slides in from above leaves ours in front. It is asked for before and
    /// behind the picture, and a picture that may show one is thrown away.
    private func withoutMessage(_ take: () -> XCUIScreenshot) -> XCUIScreenshot? {
        let message = XCUIApplication(bundleIdentifier: "com.apple.springboard").otherElements["NotificationShortLookView"]
        for _ in 0..<3 {
            if message.exists { _ = message.waitForNonExistence(timeout: 8); continue }
            let shot = take()
            if !message.exists, isOurs { return shot }
            if hasStopped { return nil }
        }
        return nil
    }

    private func look(_ page: String) {
        Thread.sleep(forTimeInterval: 1.5)
        guard !hasStopped, isOurs else { return }
        looked += 1
        if let shot = withoutMessage({ app.screenshot() }) {
            let picture = XCTAttachment(screenshot: shot)
            picture.name = "\(pass) \(looked) \(page)"
            picture.lifetime = .keepAlways
            add(picture)
        } else {
            print("AUDIT-NO-PICTURE\t\(pass)\t\(page)\ta message of another app lay over it")
        }
        do {
            try app.performAccessibilityAudit(for: .all) { issue in
                let element = issue.element, frame = element?.frame ?? .zero
                // What lies behind a bar or on the side that is not shown is measured too, against what stands before it: no find of ours.
                let behind = issue.auditType == .contrast && element.map { !$0.isHittable } ?? true
                let about = [self.pass, page, (behind ? "behind something: " : "") + Self.name(issue.auditType), issue.compactDescription, element?.label ?? "-",
                             "\(Int(frame.minX)),\(Int(frame.minY)) \(Int(frame.width))x\(Int(frame.height))"]
                print("AUDIT\t" + about.map { $0.replacingOccurrences(of: "\n", with: " ").replacingOccurrences(of: "\t", with: " ") }.joined(separator: "\t"))
                return true
            }
            print("AUDIT-PAGE\t\(pass)\t\(page)")
        } catch {
            print("AUDIT-FAILED\t\(pass)\t\(page)\t\(error.localizedDescription)")
        }
    }

    @discardableResult private func tap(_ element: XCUIElement, _ name: String) -> Bool {
        guard !hasStopped else { return false }
        _ = element.waitForExistence(timeout: 6)
        // In large letters a row may lie so far below that the list has not made it yet.
        for _ in 0..<14 where !element.exists || !element.isHittable { guard isOurs else { return false }; app.swipeUp(velocity: .slow) }
        guard isOurs else { return false }
        guard element.exists, element.isHittable else { notReached.append(name); return false }
        element.tap()
        return true
    }

    private func close() { tap(app.buttons[said("Close")].firstMatch, "close") }

    private func back() {
        guard !hasStopped, isOurs else { return }
        let button = app.navigationBars.buttons.firstMatch
        if button.waitForExistence(timeout: 4), button.isHittable { button.tap() } else { notReached.append("back") }
        Thread.sleep(forTimeInterval: 0.6)
    }

    private static func name(_ type: XCUIAccessibilityAuditType) -> String {
        let all: [(XCUIAccessibilityAuditType, String)] = [(.contrast, "contrast"), (.elementDetection, "not found by a voice"), (.hitRegion, "small to touch"),
            (.sufficientElementDescription, "no good name"), (.dynamicType, "letters do not grow"), (.textClipped, "words cut"), (.trait, "wrong kind")]
        return all.first { $0.0 == type }?.1 ?? "other \(type.rawValue)"
    }
}
