import KovanKit
import XCTest

final class FindingTests: XCTestCase {
    func testNothingTypedFindsEverybody() {
        for query in ["", "   ", "\n"] {
            XCTAssertTrue(Finding(query).isEmpty)
            XCTAssertTrue(Finding(query).finds(["release-notes"]))
            XCTAssertTrue(Finding(query).finds([nil]))
        }
        XCTAssertFalse(Finding("a").isEmpty)
    }

    func testEachWordStandsSomewhere() {
        let her = ["release-notes", "website", "Writes the notes of 1.1"]
        for query in ["release", "NOTES", "notes rel", "web wri", " 1.1 "] { XCTAssertTrue(Finding(query).finds(her), query) }
        for query in ["releases", "notes docs", "x"] { XCTAssertFalse(Finding(query).finds(her), query) }
        XCTAssertFalse(Finding("notes").finds([nil, "docs"]))
    }

    func testMarksAndTheLettersIOfTurkishAreNoHindrance() {
        for name in ["Isparta", "ısparta", "İSPARTA", "isparta", "ISPARTA"] {
            for query in ["ısp", "ISP", "isp", "İsp"] { XCTAssertTrue(Finding(query).finds([name]), "\(query) \(name)") }
        }
        XCTAssertTrue(Finding("gorev").finds(["Görev"]))
        XCTAssertTrue(Finding("Görev").finds(["gorev-1"]))
    }
}
