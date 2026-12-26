import CryptoKit
@testable import KovanKit
import ImageIO
import XCTest

/// tests/contract/v2: what the computer answers under contract 2, read with the types of this app.
final class ContractTwoVectorTests: XCTestCase {
    static func vector(_ name: String) throws -> [String: Any] {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        let data = try Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/\(name).json"))
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any], name)
    }

    private func data(_ name: String) throws -> [String: Any] {
        let reply = try XCTUnwrap(try Self.vector(name)["reply"] as? [String: Any])
        return try XCTUnwrap((reply["body"] as? [String: Any])?["data"] as? [String: Any])
    }

    /// A `/clear` at the computer took the talk away for which a task was written. Whether she had it by then is another sentence.
    func testATaskBehindAClearSaysWhetherSheHadIt() throws {
        func task(_ typed: String) throws -> HiveTask {
            try JSONDecoder().decode(HiveTask.self, from: Data(#"{"id":"6F1C2D34-5B6A-4C7D-8E9F-0123456789AB","project":"garden","text":"t","state":"unknown","why":"cleared","made_ms":1\#(typed)}"#.utf8))
        }
        XCTAssertEqual(try task(#","typed":false"#).why, .cleared)
        XCTAssertEqual(try task(#","typed":false"#).wasTyped, false)
        XCTAssertEqual(try task(#","typed":true"#).wasTyped, true)
        XCTAssertNil(try task("").wasTyped, "an older computer does not say it")
        XCTAssertNil(try task(#","typed":"no""#).wasTyped)
        var place: Any = try Self.vector("tasks")
        place = try XCTUnwrap((place as? [String: Any])?["why"])
        place = try XCTUnwrap((place as? [String: Any])?["unknown"])
        let whys = try XCTUnwrap(place as? [String])
        XCTAssertTrue(whys.contains("cleared"))
        for why in whys { XCTAssertNotNil(HiveTask.Why(rawValue: why), "the contract knows \(why)") }
    }

    func testWhatWasRefusedHasNotRun() throws {
        let part = try XCTUnwrap(Self.vector("talk")["refused"] as? [String: Any])
        let work = try JSONDecoder().decode(TalkWork.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(part["work"])))
        XCTAssertEqual(work, TalkWork(refused: 1, steps: [.init(tool: "Bash", title: "Remove the old build", ok: false, refused: true)]), "the computer counts it as failed for an older phone")
    }

    func testAnOlderComputerSaysOnlyFailed() throws {
        func work(_ text: String) throws -> TalkWork { try JSONDecoder().decode(TalkWork.self, from: Data(text.utf8)) }
        let old = try work(#"{"ran":2,"failed":1,"steps":[{"tool":"Bash","title":"swift test","ok":false}]}"#)
        XCTAssertEqual(old, TalkWork(ran: 2, failed: 1, steps: [.init(tool: "Bash", title: "swift test", ok: false)]))
        XCTAssertEqual(try work(#"{"ran":3,"failed":3,"refused":1}"#), TalkWork(ran: 3, failed: 2, refused: 1))
        XCTAssertEqual(try work(#"{"failed":1,"refused":2}"#), TalkWork(refused: 2), "never less than none")
    }

    func testAgentsWithTheirReach() throws {
        let all = try data("agents")
        let groups = try JSONDecoder().decode([SessionGroup].self, from: JSONSerialization.data(withJSONObject: all["sessions"]!))
        let panes = try XCTUnwrap(groups.first).panes
        XCTAssertEqual(panes.count, 3)
        let works = try XCTUnwrap(panes[0].reach), asks = try XCTUnwrap(panes[1].reach), shell = try XCTUnwrap(panes[2].reach)
        XCTAssertTrue(works.canType && works.talk && !works.asks)
        XCTAssertTrue(asks.canType && asks.asks)
        XCTAssertEqual([works.closes, asks.closes, shell.closes], [true, true, false])
        XCTAssertEqual([works.folder, shell.folder], ["~/work/garden", nil])
        XCTAssertNotEqual(works.moment, asks.moment)
        XCTAssertNil(shell.moment)
        XCTAssertEqual(asks.question?.command, "swift test")
        XCTAssertEqual(asks.question?.choices.map(\.role), [.allow, .deny])
        XCTAssertEqual(asks.screen.count, 4)
        XCTAssertEqual(shell.refusal, .noProcess)
        XCTAssertFalse(shell.canType)
        XCTAssertNoThrow(try JSONDecoder().decode(InboxReport.self, from: JSONSerialization.data(withJSONObject: all["inbox"]!)))
    }

    /// The computer finds a word that reads as another one. A warning is never lost on the way to the card, and never a reason
    /// to lose the question.
    func testAQuestionNamesWhatIsNotWhatItSeems() throws {
        let vector = try Self.vector("agents"), example = try XCTUnwrap(vector["look_alikes"])
        let panes = try XCTUnwrap(((try data("agents")["sessions"] as? [[String: Any]])?.first?["panes"]) as? [[String: Any]])
        var asked = try XCTUnwrap((panes[1]["reach"] as? [String: Any])?["question"] as? [String: Any])
        func read() throws -> Question { try JSONDecoder().decode(Question.self, from: JSONSerialization.data(withJSONObject: asked)) }
        XCTAssertTrue(try read().lookAlikes.isEmpty, "nothing to say about this one")
        asked["look_alikes"] = example
        let one = try XCTUnwrap(try read().lookAlikes.known.first)
        XCTAssertEqual([one.written, one.reads, one.letters, one.script.rawValue], ["\u{440}\u{430}ypal", "paypal", "\u{440}\u{430}", "Cyrillic"])
        XCTAssertTrue(try read().canBeAllowed, "named and not forbidden: nobody can say from here what was meant")
        asked["look_alikes"] = nil
        XCTAssertTrue(try read().lookAlikes.isEmpty, "a computer of before")
        for odd in [["paypal"], [["word": 1]], "paypal", 7] as [Any] {
            asked["look_alikes"] = odd
            let question = try read()
            XCTAssertTrue(question.lookAlikes.hasUnreadable && question.lookAlikes.known.isEmpty, "\(odd): it still says that there is something")
            XCTAssertEqual(question.choices.count, 2)
        }
    }

    /// Only a plain true gives the phone the right to close her, and nothing else is taken for one.
    func testClosingIsOnlyWhereTheComputerSaysSo() throws {
        for (word, closes) in [("true", true), ("false", false), ("null", false), ("\"true\"", false), ("1", false)] {
            let reach = try JSONDecoder().decode(AgentReach.self, from: Data(#"{"pin": "1", "process": "2", "moment": "w", "closes": \#(word), "background": \#(word)}"#.utf8))
            XCTAssertEqual([reach.closes, reach.background], [closes, closes], word)
        }
        for moment in ["null", "\"\"", "7"] {
            let reach = try JSONDecoder().decode(AgentReach.self, from: Data(#"{"pin": "1", "process": "2", "moment": \#(moment), "closes": true}"#.utf8))
            XCTAssertFalse(reach.closes, "nobody could tell whether she still stands as she was seen")
        }
        let old = try JSONDecoder().decode(AgentReach.self, from: Data(#"{"pin": "1", "process": "2"}"#.utf8))
        XCTAssertFalse(old.closes || old.background)
    }

    /// The same examples as on Android, so that a question looks and asks alike on both phones.
    func testTheExampleQuestions() throws {
        let examples = try XCTUnwrap(try Self.vector("agents")["questions"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(examples.count, 7)
        for example in examples {
            let about = try XCTUnwrap(example["about"] as? String)
            let question = try JSONDecoder().decode(Question.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(example["question"])))
            XCTAssertEqual(question.isPlainPermission, try XCTUnwrap(example["plain"] as? Bool), about)
            XCTAssertEqual(question.choices.filter(\.asksOnceMore).map(\.n), try XCTUnwrap(example["asks_once_more"] as? [Int]), about)
        }
    }

    func testEveryNoHasItsMeaning() throws {
        func answer(_ name: String) throws -> ComputerSource.Answer {
            let reply = try XCTUnwrap(try Self.vector(name)["reply"] as? [String: Any])
            return .init(status: try XCTUnwrap(reply["status"] as? Int), body: try JSONSerialization.data(withJSONObject: XCTUnwrap(reply["body"])))
        }
        XCTAssertEqual(ComputerSource.given(try answer("too-many")), .tooMany)
        XCTAssertEqual(ComputerSource.given(try answer("no-project")), .noProject)
        XCTAssertEqual(ComputerSource.given(try answer("bad-request")), .badText, "nothing was kept, and asking again does not help")
        let refused = try answer("pair-refused")
        XCTAssertEqual([refused.status == 403, refused.refusal?.error == "pairing_refused"], [true, true])
    }

    func testEveryAnswerToAFileHasItsMeaning() throws {
        func answer(_ name: String, why: String? = nil) throws -> ComputerSource.Answer {
            let reply = try XCTUnwrap(try Self.vector(name)["reply"] as? [String: Any])
            var body = try XCTUnwrap(reply["body"] as? [String: Any])
            if let why { body["why"] = why }
            return .init(status: try XCTUnwrap(reply["status"] as? Int), body: try JSONSerialization.data(withJSONObject: body))
        }
        let id = try XCTUnwrap(UUID(uuidString: "0B2E9C54-6D1A-4F0E-9A57-3C1D2E4F5A6B"))
        XCTAssertEqual(ComputerSource.put(try answer("file"), of: id), .there(SentFile(id: id, name: "Garden.jpg", kind: .jpeg)))
        XCTAssertEqual(ComputerSource.put(try answer("file"), of: UUID()), .notAllowed, "the answer to another file")
        XCTAssertEqual(ComputerSource.put(try answer("bad-file"), of: id), .hasPlace)
        XCTAssertEqual(ComputerSource.put(try answer("bad-file", why: "kind"), of: id), .wrongKind)
        XCTAssertEqual(ComputerSource.put(try answer("bad-file", why: "broken"), of: id), .noAnswer, "the same bytes once more")
        XCTAssertEqual(ComputerSource.put(try answer("too-long"), of: id), .tooLong)
        XCTAssertEqual(ComputerSource.put(try answer("no-room"), of: id), .noRoom)
        XCTAssertEqual(try answer("no-file").refusal?.error, "no_file")
        let limits = try JSONDecoder().decode(FileLimits.self, from: try answer("file-limits").body)
        XCTAssertEqual([limits.largest(.text), limits.largest(.other), limits.withWords], [250_000, nil, 4])
        XCTAssertTrue(limits.withTasks)
        let old = try JSONDecoder().decode(FileLimits.self, from: Data(#"{"limits":{"text":1},"with_words":4}"#.utf8))
        XCTAssertFalse(old.withTasks, "a computer that does not say it")
    }

    func testTheTalkNamesTheFilesAndAnOddOneHidesNothing() throws {
        var talk = try data("talk-files")
        func files() throws -> [TalkItem.File] {
            let page = try JSONDecoder().decode(TalkPage.self, from: JSONSerialization.data(withJSONObject: talk))
            let item = try XCTUnwrap(page.items.first { !$0.files.isEmpty })
            guard case .text(let text, _) = item.body else { XCTFail("no words"); return [] }
            XCTAssertFalse(text.isEmpty)
            return item.files
        }
        let now = try files()
        XCTAssertEqual(now.count, 2)
        XCTAssertEqual(now.last?.kind, .gone)
        var items = try XCTUnwrap(talk["items"] as? [[String: Any]])
        let place = try XCTUnwrap(items.firstIndex { $0["files"] != nil })
        let own = try XCTUnwrap(items[place]["files"] as? [Any])
        items[place]["files"] = [["name": 7], "x", ["name": "Film.mov", "kind": "film"]] + own
        talk["items"] = items
        XCTAssertEqual(try files().map(\.kind), [.other] + now.map(\.kind))
    }

    func testTheSignatureOfAFileCoversItsBytes() throws {
        var signer = RequestSigner(device: "d", fingerprint: "f", key: PhoneKey(publicKey: Data()) { $0 })
        signer.word = { Data(0..<16) }
        var request = URLRequest(url: try XCTUnwrap(URL(string: "https://192.0.2.1:1/v2/file?id=1&name=a")))
        (request.httpMethod, request.httpBody) = ("POST", Data("hello".utf8))
        try signer.sign(&request)
        XCTAssertNil(request.value(forHTTPHeaderField: "Kovan-Body"), "only a file says it")
        request.setValue("", forHTTPHeaderField: "Kovan-Body")
        try signer.sign(&request)
        let hash = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
        XCTAssertEqual(request.value(forHTTPHeaderField: "Kovan-Body"), hash)
        let signed = try XCTUnwrap(request.value(forHTTPHeaderField: "Kovan-Signature"))
        XCTAssertEqual(signed, RequestSigner.base64url(Data(RequestSigner.text(
            fingerprint: "f", method: "POST", path: "/v2/file", query: "id=1&name=a", time: try XCTUnwrap(request.value(forHTTPHeaderField: "Kovan-Time")),
            word: RequestSigner.base64url(Data(0..<16)), body: Data("hello".utf8)).utf8)))
    }

    static func facts(_ data: Data) throws -> [CFString: Any] {
        let source = try XCTUnwrap(CGImageSourceCreateWithData(data as CFData, nil))
        return try XCTUnwrap(CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any])
    }

    /// Taken upright, with the place, the time and the phone inside.
    static func photoWithAPlace(_ type: String) throws -> Data {
        let context = try XCTUnwrap(CGContext(data: nil, width: 3000, height: 1500, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
                                              bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        let data = NSMutableData()
        let target = try XCTUnwrap(CGImageDestinationCreateWithData(data, type as CFString, 1, nil), type)
        CGImageDestinationAddImage(target, try XCTUnwrap(context.makeImage()), [
            kCGImagePropertyOrientation: 6,
            kCGImagePropertyGPSDictionary: [kCGImagePropertyGPSLatitude: 41.0, kCGImagePropertyGPSLatitudeRef: "N"],
            kCGImagePropertyTIFFDictionary: [kCGImagePropertyTIFFModel: "A phone"],
            kCGImagePropertyExifDictionary: [kCGImagePropertyExifDateTimeOriginal: "2026:01:01 10:00:00"],
        ] as [CFString: Any] as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(target))
        XCTAssertNotNil(try facts(data as Data)[kCGImagePropertyGPSDictionary], "the photo of the test has a place")
        return data as Data
    }

    func testAPhotoLeavesItsPlaceOnThePhone() throws {
        let made = try XCTUnwrap(FileForm.photo(try Self.photoWithAPlace("public.jpeg")))
        let now = try Self.facts(made)
        XCTAssertNil(now[kCGImagePropertyGPSDictionary])
        XCTAssertNil((now[kCGImagePropertyTIFFDictionary] as? [CFString: Any])?[kCGImagePropertyTIFFModel])
        XCTAssertNil((now[kCGImagePropertyExifDictionary] as? [CFString: Any])?[kCGImagePropertyExifDateTimeOriginal])
        XCTAssertEqual([now[kCGImagePropertyPixelWidth] as? Int, now[kCGImagePropertyPixelHeight] as? Int], [1000, 2000], "smaller, and upright")
        XCTAssertEqual(FileForm.kind(of: made), .jpeg)
        XCTAssertNil(FileForm.photo(Data("no picture".utf8)))
    }

    func testAStateOfTomorrowIsNeverDeleted() throws {
        let all = try XCTUnwrap(try data("tasks")["tasks"] as? [[String: Any]])
        var one = try XCTUnwrap(all.first { $0["state"] as? String == "working" })
        for (state, isFree) in [("resting", false), ("working", false), ("done", true), ("unknown", true)] {
            one["state"] = state
            let task = try JSONDecoder().decode(HiveTask.self, from: JSONSerialization.data(withJSONObject: one))
            XCTAssertEqual(task.canBeForgotten, isFree, state)
            XCTAssertFalse(task.canBeDropped, state)
        }
    }

    func testATalk() throws {
        let page = try JSONDecoder().decode(TalkPage.self, from: JSONSerialization.data(withJSONObject: try data("talk")))
        XCTAssertEqual([page.source, page.cursor], ["s-1", "c-3"])
        XCTAssertTrue(page.more)
        XCTAssertEqual(page.items.map(\.who), [.me, .agent, .agent])
        XCTAssertEqual(page.items[0].said, UUID(uuidString: "6F1C2D34-5B6A-4C7D-8E9F-0123456789AB"))
        guard case .work(let work) = page.items[1].body else { return XCTFail("no work") }
        XCTAssertEqual([work.read, work.edited, work.ran, work.steps.count], [12, 2, 1, 2])
        XCTAssertEqual(page.items[2].body, .text("110 test geçti, hata yok.", cut: false))
        XCTAssertEqual(page.doing, TalkWork(ran: 1, steps: [.init(tool: "Bash", title: "swift build")]))
    }

    func testTheSignaturesAreGoodForCryptoKit() throws {
        let v = try Self.vector("signature")
        func raw(_ text: String) throws -> Data {
            var s = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            while s.count % 4 != 0 { s += "=" }
            return try XCTUnwrap(Data(base64Encoded: s))
        }
        let key = try P256.Signing.PublicKey(x963Representation: raw(XCTUnwrap(v["public_key"] as? String)))
        let requests = try XCTUnwrap(v["requests"] as? [[String: Any]])
        XCTAssertEqual(requests.count, 3)
        for request in requests {
            let signature = try P256.Signing.ECDSASignature(derRepresentation: raw(XCTUnwrap(request["signature"] as? String)))
            let text = try XCTUnwrap(request["text"] as? String)
            XCTAssertTrue(key.isValidSignature(signature, for: Data(text.utf8)))
            XCTAssertFalse(key.isValidSignature(signature, for: Data((text + "x").utf8)))
        }
    }

    func testProjectsAndTasksAreRead() throws {
        struct Folders: Decodable { let projects: [Project] }
        struct List: Decodable { let tasks: [HiveTask] }
        let projects = try read(Folders.self, "projects").projects
        XCTAssertEqual(projects.map(\.name), ["garden", "letters"])
        XCTAssertEqual(projects[0].place, "~/work/garden")
        let tasks = try read(List.self, "tasks").tasks
        XCTAssertEqual(tasks.map(\.state), [.waiting, .working, .needsYou, .done, .unknown])
        XCTAssertEqual(tasks.map(\.why), [.busy, nil, nil, nil, .ended])
        XCTAssertEqual(tasks[3].result, "All 110 tests pass.")
        XCTAssertEqual(tasks[0].agent?.name, "ada")
        XCTAssertNil(tasks[4].agent)
        XCTAssertEqual(tasks.map(\.canBeDropped), [true, false, false, false, false])
        XCTAssertEqual(tasks.map(\.canBeForgotten), [false, false, false, true, true])
    }

    func testWhatHappenedIsRead() throws {
        let told = try read(Happened.self, "happened")
        XCTAssertEqual(told.rows.map(\.name), ["claude %0", "claude %2"], "the latest first, as the computer says")
        XCTAssertEqual(told.rows.map(\.finished), [3, 1])
        XCTAssertEqual(told.rows.map(\.asked), [1, 0])
        XCTAssertEqual(told.rows[0].agent, AgentID(pin: "4242.1797800000.0.0.0.4250", process: "4260.1797800100000000"))
        XCTAssertNil(told.rows[0].ended)
        XCTAssertEqual(told.rows[1].latest, Date(timeIntervalSince1970: 1_797_797_200), "her end is the latest")
        XCTAssertEqual([told.isComplete, told.hasMore], [true, false])
        XCTAssertEqual(told.cursor, "5b0c9e2f7a1d4c38-1f4")
        for (name, isComplete) in [("nothing", true), ("gap", false)] {
            let part = try XCTUnwrap(Self.vector("happened")[name] as? [String: Any])["data"]
            let one = try JSONDecoder().decode(Happened.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(part)))
            XCTAssertTrue(one.rows.isEmpty)
            XCTAssertEqual(one.isComplete, isComplete, name)
        }
    }

    private func read<T: Decodable>(_ type: T.Type, _ name: String) throws -> T {
        let reply = try XCTUnwrap(Self.vector(name)["reply"] as? [String: Any])
        return try JSONDecoder().decode(Envelope<T>.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(reply["body"]))).data
    }
}
