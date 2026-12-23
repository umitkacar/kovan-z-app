import XCTest
@testable import KovanKit

final class AgentSourceTests: XCTestCase {
    private func read<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        try JSONDecoder().decode(type, from: Data(json.utf8))
    }

    // MARK: reach

    func testAVersionOnePaneHasNoReachAndKeepsItsState() throws {
        let pane = try read(Pane.self, #"{"id":"%3","name":"docs","window":"1 docs","agent":"claude","state":"working"}"#)
        XCTAssertNil(pane.reach)
        XCTAssertEqual(pane.state, .working)
    }

    func testReachNamesTheAgentAndHerQuestion() throws {
        let pane = try read(Pane.self, #"""
        {"id":"%3","name":"docs","window":"1 docs","agent":"claude","state":"blocked","reach":{"pin":"11.17.0.1.3.61",
         "process":"70.99","talk":true,"question":{"hash":"ab","title":"Open the pull request?","command":"gh pr create",
         "choices":[{"n":1,"label":"Yes","role":"allow"},{"n":2,"label":"Yes, always","role":"always"},{"n":3,"label":"No","role":"deny"},
         {"n":4,"label":"Later","role":"a new word"}]},"screen":["Do you want to proceed?"]}}
        """#)
        let reach = try XCTUnwrap(pane.reach)
        XCTAssertEqual(reach.agent, AgentID(pin: "11.17.0.1.3.61", process: "70.99"))
        XCTAssertTrue(reach.talk)
        XCTAssertTrue(reach.canType)
        XCTAssertEqual(reach.question?.choices.map(\.role), [.allow, .always, .deny, .other])
        XCTAssertEqual(reach.screen, ["Do you want to proceed?"])
    }

    func testNobodyTypesWithoutACertainProcess() throws {
        XCTAssertFalse(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","talk":true}"#).canType)
        XCTAssertFalse(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":null,"talk":true}"#).canType)
        XCTAssertFalse(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"","talk":true}"#).canType)
        XCTAssertFalse(try read(AgentReach.self, #"{"pin":"","process":"7.8","talk":true}"#).canType)
    }

    func testARefusalThatCannotBeReadIsStillARefusal() throws {
        func refusal(_ json: String) throws -> AgentReach.Refusal? {
            try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"7.8","talk":true"# + json + "}").refusal
        }
        XCTAssertEqual(try refusal(#","refusal":"split""#), .split)
        XCTAssertEqual(try refusal(#","refusal":"a new word""#), .unknown)
        XCTAssertEqual(try refusal(#","refusal":7"#), .unknown)
        XCTAssertNil(try refusal(#","refusal":null"#))
        XCTAssertNil(try refusal(""))
    }

    /// The person must never write a message over a question that only the computer could read.
    func testAQuestionThatCannotBeReadIsStillAQuestion() throws {
        let whole = #"{"hash":"ab","title":"Go on?","choices":[]}"#
        for question in [#"{"hash":7,"title":"Go on?","choices":[]}"#, #"{"hash":"ab","title":"Go on?","choices":[{"n":"one"}]}"#,
                         #"{"hash":"ab","title":"Go on?"}"#, #"{"hash":"ab","title":"Go on?","choices":[{"n":1,"label":"Yes","role":null}]}"#, "7"] {
            let reach = try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"7.8","talk":true,"question":\#(question)}"#)
            XCTAssertNil(reach.question, question)
            XCTAssertTrue(reach.asks, question)
        }
        XCTAssertTrue(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"7.8","question":\#(whole)}"#).asks)
        XCTAssertFalse(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"7.8","question":null}"#).asks)
        XCTAssertFalse(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"7.8"}"#).asks)
    }

    func testOnlyTrueOpensATalk() throws {
        for value in ["1", #""true""#, "null", "false"] {
            XCTAssertFalse(try read(AgentReach.self, #"{"pin":"1.2.3.4.5.6","process":"7.8","talk":\#(value)}"#).talk, value)
        }
    }

    func testABrokenReachOpensNothingAndThePaneStays() throws {
        let pane = try read(Pane.self, #"{"id":"%3","name":"docs","agent":"claude","state":"idle","reach":{"talk":true}}"#)
        XCTAssertNil(pane.reach)
        XCTAssertEqual(pane.state, .idle)
    }

    // MARK: talk

    func testATalkReadsTextWorkAndTheIdOfAMessageFromThePhone() throws {
        let id = UUID()
        let page = try read(TalkPage.self, #"""
        {"source":"s1","cursor":"c9","more":true,"items":[
         {"id":"a","at_ms":1766000000000,"who":"me","text":"Write the notes","said":"\#(id.uuidString.lowercased())"},
         {"id":"b","at_ms":1766000001500,"who":"agent","work":{"read":12,"edited":2,"ran":3,"failed":-1,"steps":[{"tool":"Bash","title":"swift test","ok":true}]}},
         {"id":"c","at_ms":1766000002000,"who":"agent","text":"Done.","cut":true}]}
        """#)
        XCTAssertTrue(page.more)
        XCTAssertEqual(page.items.map(\.who), [.me, .agent, .agent])
        XCTAssertEqual(page.items[0].said, id)
        XCTAssertEqual(page.items[0].at, Date(timeIntervalSince1970: 1_766_000_000))
        XCTAssertEqual(page.items[1].body, .work(TalkWork(read: 12, edited: 2, ran: 3, steps: [.init(tool: "Bash", title: "swift test", ok: true)])))
        XCTAssertEqual(page.items[2].body, .text("Done.", cut: true))
    }

    func testATalkWithoutItsSourceOrWithAnUnknownSpeakerIsRefused() {
        XCTAssertThrowsError(try read(TalkPage.self, #"{"cursor":"c","items":[]}"#))
        XCTAssertThrowsError(try read(TalkPage.self, #"{"source":"s","cursor":"c"}"#))
        XCTAssertThrowsError(try read(TalkItem.self, #"{"id":"a","at_ms":1,"who":"system","text":"x"}"#))
    }

    func testAKindFromANewerKovanDoesNotHideTheRest() throws {
        let page = try read(TalkPage.self, #"{"source":"s","cursor":"c","items":[{"id":"a","at_ms":1,"who":"agent","picture":{}},{"id":"b","at_ms":2,"who":"agent","text":"Here."}]}"#)
        XCTAssertEqual(page.items.map(\.body), [.other, .text("Here.", cut: false)])
    }

    // MARK: a computer of version 1

    func testAVersionOneComputerNeverTypes() async throws {
        let link = "kovan://pair?v=1&host=127.0.0.1&port=1024&fp=\(String(repeating: "0", count: 64))&code=\(String(repeating: "A", count: 43))&name=Mac"
        let pairing = Pairing(offer: try PairingOffer.parse(link), token: "t", deviceID: "d", serverName: "Mac")
        let source = ReadOnlySource(client: try XCTUnwrap(KovanClient(pairing: pairing)))
        let agent = AgentID(pin: "1.2.3.4.5.6", process: "7.8")
        let said = await source.say("hello", to: agent, id: UUID())
        XCTAssertEqual(said, .notReady(.unknown))
        do {
            _ = try await source.talk(with: agent, .latest)
            XCTFail("no talk in version 1")
        } catch { XCTAssertEqual(error as? TalkError, .noTalk) }
        do {
            _ = try await source.terminal(of: agent, size: TerminalSize(columns: 80, rows: 24))
            XCTFail("an agent of version 2 has no terminal in version 1")
        } catch { XCTAssertEqual(error as? KovanError, .notFound) }
        XCTAssertFalse(ReadOnlySource.watching(session: "work", pane: "%3").canType)
    }
}
