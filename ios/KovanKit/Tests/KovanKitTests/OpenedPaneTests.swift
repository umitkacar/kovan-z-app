import KovanKit
import XCTest

final class OpenedPaneTests: XCTestCase {
    private let shell = AgentID(pin: "1.2.3.4.5", process: "5.100")

    private func pane(_ process: String?, pin: String = "1.2.3.4.5", agent: String? = nil, refusal: AgentReach.Refusal? = nil) -> Pane {
        Pane(id: "%4", name: "zsh %4", agent: agent, state: .working, reach: AgentReach(agent: AgentID(pin: pin, process: process), talk: false, refusal: refusal))
    }

    func testAShellStaysWhileAnotherProgramIsInFront() {
        let now = OpenedPane(shell, in: pane("9.300"), isShell: true)
        XCTAssertNotNil(now.terminal)
        XCTAssertEqual(now.shown, pane("9.300"))
        XCTAssertNil(now.hers, "what is typed as a message belongs to a program and not to a pane")
    }

    func testAnythingElseEndsWithItsProgram() {
        let now = OpenedPane(shell, in: pane("9.300"), isShell: false)
        XCTAssertNil(now.terminal)
        XCTAssertNil(now.shown)
        XCTAssertNil(now.hers)
    }

    func testAShellEndsWithItsPane() {
        for gone in [nil, pane("5.100", pin: "1.2.3.4.6"), Pane(id: "%4", name: "zsh %4", agent: nil, state: .unknown)] {
            let now = OpenedPane(shell, in: gone, isShell: true)
            XCTAssertNil(now.terminal)
            XCTAssertNil(now.shown)
        }
    }

    func testAnAgentThatBeginsInAShellDoesNotTakeThePage() {
        let now = OpenedPane(shell, in: pane("9.300", agent: "claude"), isShell: true)
        XCTAssertNotNil(now.terminal, "it is still the terminal of the shell")
        XCTAssertNil(now.hers)
        XCTAssertEqual(now.shown?.isAgent, false)
        XCTAssertEqual(now.shown?.state, .unknown, "her state is not that of the shell")
        XCTAssertEqual(now.shown?.name, "zsh %4")
    }

    func testTheRightsAreThoseOfTheLastReading() {
        XCTAssertEqual(OpenedPane(shell, in: pane("9.300"), isShell: true).terminal?.canType, true)
        XCTAssertEqual(OpenedPane(shell, in: pane("9.300", refusal: .split), isShell: true).terminal?.canType, false)
    }

    func testAProgramThatIsNotCertainIsADoubtAndNoEnd() {
        let now = OpenedPane(shell, in: pane(nil, refusal: .noProcess), isShell: false)
        XCTAssertNotNil(now.hers)
        XCTAssertEqual(now.terminal?.canType, false)
        XCTAssertEqual(OpenedPane(shell, in: pane("5.100"), isShell: false).hers, pane("5.100"))
    }
}
