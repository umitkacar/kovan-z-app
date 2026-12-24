import Foundation

/// The same project on another computer of this phone. It is a fact for the person and holds nobody back; that there is none is
/// never said, since the phone knows only what the others have told it.
public struct SameProject: Equatable, Sendable, Identifiable {
    /// The computer, by its certificate.
    public let computer: String
    public let branch: String?
    public let isSameBranch: Bool
    /// Both have something that is not committed, on one branch: that is where work gets lost.
    public let bothOpen: Bool
    public var id: String { computer }

    init(_ mine: ProjectWord, _ other: ProjectWord, on computer: String) {
        self.computer = computer
        branch = other.branch
        isSameBranch = mine.branch != nil && mine.branch == other.branch
        bothOpen = isSameBranch && mine.open == true && other.open == true
    }

    private var weight: Int { bothOpen ? 2 : isSameBranch ? 1 : 0 }

    /// Of each computer what matters most, and those first that matter most.
    static func found(_ mine: ProjectWord, among others: [String: Set<ProjectWord>]) -> [SameProject] {
        others.compactMap { computer, words in
            words.filter { $0.same == mine.same }.map { SameProject(mine, $0, on: computer) }
                .min { ($1.weight, $0.branch ?? "") < ($0.weight, $1.branch ?? "") }
        }
        .sorted { ($1.weight, $0.computer) < ($0.weight, $1.computer) }
    }
}
