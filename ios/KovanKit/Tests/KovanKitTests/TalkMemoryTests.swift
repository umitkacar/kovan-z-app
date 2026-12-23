@testable import KovanKit
import XCTest

final class TalkMemoryTests: XCTestCase {
    private var folder: URL!
    private var memory: TalkMemory { TalkMemory(folder: folder) }

    override func setUp() {
        folder = FileManager.default.temporaryDirectory.appending(path: "talk-\(UUID().uuidString)", directoryHint: .isDirectory)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: folder)
    }

    func testADraftSurvivesANewStart() {
        let text = "Şu işi bitir, sonra\nİzmir notlarını yaz 🐝"
        let note = TalkMemory.Note(source: "s1", lastRead: "i9", draft: text, outgoing: .init(text: "gönder"))
        XCTAssertTrue(memory.save(note, for: "pin-1/100"))
        XCTAssertEqual(try TalkMemory(folder: folder).load("pin-1/100"), note)
    }

    func testAnotherRunOfTheSameAgentFindsNothing() {
        XCTAssertTrue(memory.save(.init(draft: "for the first one"), for: "pin-1/100"))
        XCTAssertEqual(try memory.load("pin-1/200"), .init())
    }

    func testAnEmptyNoteLeavesNoFile() throws {
        XCTAssertTrue(memory.save(.init(), for: "a"))
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
        XCTAssertTrue(memory.save(.init(draft: "x"), for: "a"))
        XCTAssertTrue(memory.save(.init(), for: "a"))
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: folder.path), [])
    }

    func testTheFolderNamesNoAgentAndStaysOutOfBackups() throws {
        XCTAssertTrue(memory.save(.init(draft: "x"), for: "secret-project/7"))
        let names = try FileManager.default.contentsOfDirectory(atPath: folder.path)
        XCTAssertEqual(names.count, 1)
        XCTAssertNotNil(names[0].range(of: "^[0-9a-f]{64}[.]json$", options: .regularExpression), names[0])
        XCTAssertEqual(try folder.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    func testUnpairForgetsEverything() {
        XCTAssertTrue(memory.save(.init(draft: "x"), for: "a"))
        XCTAssertTrue(memory.save(.init(draft: "y"), for: "b"))
        XCTAssertTrue(memory.clear())
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
        XCTAssertEqual(try memory.load("a"), .init())
        XCTAssertTrue(memory.clear(), "nothing there is also forgotten")
    }

    func testAScreenThatIsStillOpenCannotWriteItsDraftBack() throws {
        let open = memory
        XCTAssertTrue(open.save(.init(draft: "x"), for: "a"))
        XCTAssertTrue(memory.clear())
        XCTAssertFalse(open.save(.init(draft: "x"), for: "a"))
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
        XCTAssertTrue(memory.save(.init(draft: "of the next pairing"), for: "a"))
    }

    func testOnlyOldNotesArePruned() throws {
        let now = Date.now
        XCTAssertTrue(memory.save(.init(draft: "old"), for: "old", now: now.addingTimeInterval(-31 * 86_400)))
        XCTAssertTrue(memory.save(.init(draft: "new"), for: "new", now: now.addingTimeInterval(-29 * 86_400)))
        let damaged = folder.appending(path: "damaged.json")
        try Data("{".utf8).write(to: damaged)
        memory.prune(now: now)
        XCTAssertEqual(try memory.load("old"), .init())
        XCTAssertEqual(try memory.load("new").draft, "new")
        XCTAssertTrue(FileManager.default.fileExists(atPath: damaged.path), "what cannot be read is not judged")
    }

    /// The app wakes behind a locked screen, reads, and the person unlocks and writes. The rights stand for the lock.
    func testANoteThatCannotBeReadIsNotReplaced() throws {
        let note = TalkMemory.Note(draft: "first", outgoing: .init(text: "on its way"))
        XCTAssertTrue(memory.save(note, for: "a"))
        let file = folder.appending(path: try FileManager.default.contentsOfDirectory(atPath: folder.path)[0]).path
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: file)
        XCTAssertThrowsError(try memory.load("a")) { XCTAssertEqual($0 as? TalkMemory.Unreadable, .init()) }
        XCTAssertFalse(memory.save(.init(draft: "second"), for: "a"))
        XCTAssertFalse(memory.save(.init(), for: "a"), "an empty note does not remove it either")
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file)
        XCTAssertEqual(try memory.load("a"), note)
    }

    func testTheBackupMarkComesBack() throws {
        XCTAssertTrue(memory.save(.init(draft: "x"), for: "a"))
        var values = URLResourceValues()
        values.isExcludedFromBackup = false
        try folder.setResourceValues(values)
        XCTAssertTrue(memory.save(.init(draft: "y"), for: "a"))
        // macOS shows a mark that was taken off a moment ago up to 0.2 s late.
        let end = Date.now.addingTimeInterval(3)
        var marked = false
        while !marked, Date.now < end {
            marked = try URL(filePath: folder.path).resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true
            if !marked { Thread.sleep(forTimeInterval: 0.02) }
        }
        XCTAssertTrue(marked)
    }

    func testAFailedSaveSaysSo() throws {
        try Data().write(to: folder) // a file stands where the folder should be
        XCTAssertFalse(memory.save(.init(draft: "x"), for: "a"))
    }
}
