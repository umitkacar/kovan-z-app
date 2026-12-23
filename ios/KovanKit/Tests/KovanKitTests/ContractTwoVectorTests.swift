import CryptoKit
@testable import KovanKit
import ImageIO
import XCTest

/// tests/contract/v2: what the computer answers under contract 2, read with the types of this app.
final class ContractTwoVectorTests: XCTestCase {
    private func vector(_ name: String) throws -> [String: Any] {
        var folder = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { folder.deleteLastPathComponent() }
        let data = try Data(contentsOf: folder.appendingPathComponent("tests/contract/v2/\(name).json"))
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any], name)
    }

    private func data(_ name: String) throws -> [String: Any] {
        let reply = try XCTUnwrap(try vector(name)["reply"] as? [String: Any])
        return try XCTUnwrap((reply["body"] as? [String: Any])?["data"] as? [String: Any])
    }

    func testAgentsWithTheirReach() throws {
        let all = try data("agents")
        let groups = try JSONDecoder().decode([SessionGroup].self, from: JSONSerialization.data(withJSONObject: all["sessions"]!))
        let panes = try XCTUnwrap(groups.first).panes
        XCTAssertEqual(panes.count, 3)
        let works = try XCTUnwrap(panes[0].reach), asks = try XCTUnwrap(panes[1].reach), shell = try XCTUnwrap(panes[2].reach)
        XCTAssertTrue(works.canType && works.talk && !works.asks)
        XCTAssertTrue(asks.canType && asks.asks)
        XCTAssertEqual(asks.question?.command, "swift test")
        XCTAssertEqual(asks.question?.choices.map(\.role), [.allow, .deny])
        XCTAssertEqual(asks.screen.count, 4)
        XCTAssertEqual(shell.refusal, .noProcess)
        XCTAssertFalse(shell.canType)
        XCTAssertNoThrow(try JSONDecoder().decode(InboxReport.self, from: JSONSerialization.data(withJSONObject: all["inbox"]!)))
    }

    /// The same examples as on Android, so that a question looks and asks alike on both phones.
    func testTheExampleQuestions() throws {
        let examples = try XCTUnwrap(try vector("agents")["questions"] as? [[String: Any]])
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
            let reply = try XCTUnwrap(try vector(name)["reply"] as? [String: Any])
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
            let reply = try XCTUnwrap(try vector(name)["reply"] as? [String: Any])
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
        let v = try vector("signature")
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

    private func read<T: Decodable>(_ type: T.Type, _ name: String) throws -> T {
        let reply = try XCTUnwrap(vector(name)["reply"] as? [String: Any])
        return try JSONDecoder().decode(Envelope<T>.self, from: JSONSerialization.data(withJSONObject: XCTUnwrap(reply["body"]))).data
    }
}
