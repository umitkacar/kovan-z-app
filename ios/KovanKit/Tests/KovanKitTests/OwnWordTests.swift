@testable import KovanKit
import XCTest

final class OwnWordTests: XCTestCase {
    private let several = "(more than one can be chosen)", everywhere = "(everywhere in the file)"
    private func question(_ command: String, _ own: String, _ more: String = "") throws -> Question {
        let text = String(decoding: try JSONEncoder().encode(command), as: UTF8.self)
        return try JSONDecoder().decode(Question.self, from: Data(#"{"hash":"a","title":"?","command":\#(text),"command_cut":false,"command_altered":false,"answerable":true,"own_words":\#(own)\#(more),"choices":[{"n":1,"label":"Yes","role":"allow"}]}"#.utf8))
    }
    private func said(_ question: Question) -> String? { question.command { $0 == .several ? "(birden çok)" : "(her yerde)" } }

    func testTheComputersOwnWordsAreSaidInThePersonsLanguage() throws {
        let one = try question("Which ones?  \(several)\n- a\n- b", #"[{"code":"several","line":0,"text":"\#(several)"}]"#)
        XCTAssertEqual(said(one), "Which ones?  (birden çok)\n- a\n- b")
        XCTAssertEqual(one.command, "Which ones?  \(several)\n- a\n- b", "what is allowed is what came")
        XCTAssertTrue(one.canBeAllowed)
        let two = try question("x \(everywhere)\n\n? \(several)", #"[{"code":"several","line":2,"text":"\#(several)"},{"code":"everywhere","line":0,"text":"\#(everywhere)"}]"#)
        XCTAssertEqual(said(two), "x (her yerde)\n\n? (birden çok)")
    }

    /// She writes them too, and then they are hers.
    func testTheSameWordsElsewhereStay() throws {
        let hers = "echo \(several)\nrm x \(several)"
        XCTAssertEqual(said(try question(hers, "[]")), hers)
        XCTAssertEqual(said(try question(hers, #"[{"code":"several","line":1,"text":"\#(several)"}]"#)), "echo \(several)\nrm x (birden çok)")
        XCTAssertEqual(said(try question("\(several) and more", #"[{"code":"several","line":0,"text":"\#(several)"}]"#)), "\(several) and more", "it stands at the end of a line")
    }

    func testWhatIsNotUnderstoodStaysAsItIs() throws {
        let command = "x \(several)"
        for own in [#"[{"code":"tomorrow","line":0,"text":"\#(several)"}]"#, #"[{"code":"several","line":7,"text":"\#(several)"}]"#, #"[{"code":"several","line":-1,"text":"\#(several)"}]"#,
                    #"[{"code":"several","line":0,"text":""}]"#, #"[{"code":"several"}]"#, "null", #""several""#] {
            XCTAssertEqual(said(try question(command, own)), command, own)
        }
        XCTAssertEqual(said(try question("\(command)", #"[7,{"code":"several","line":0,"text":"\#(several)"}]"#)), "x (birden çok)", "one that is broken takes nothing from the others")
    }

    func testOnlyASessionsNameIsNamedAsTheReason() throws {
        XCTAssertTrue(try question("x", "[]", #","altered_by":"session_name""#).isStoppedByASessionsName)
        for more in ["", #","altered_by":null"#, #","altered_by":"moon""#, #","altered_by":7"#] { XCTAssertFalse(try question("x", "[]", more).isStoppedByASessionsName, more) }
    }
}
