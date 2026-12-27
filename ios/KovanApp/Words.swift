import Foundation
import KovanKit

/// The words for states, in the person's language. They are KOVAN's own (its English and Turkish catalog),
/// so the phone and the computer call a state by the same name. KovanKit's `PaneLook.word` stays the English
/// identifier: code compares it, a person reads these.
enum Words {
    /// What the computer itself says within a command.
    static func own(_ code: OwnWord.Code) -> String {
        switch code {
        case .everywhere: String(localized: "(everywhere in the file)", comment: "At the end of a line that names a file: the change is made at every place of it")
        case .several: String(localized: "(more than one can be chosen)", comment: "At the end of a question of an agent with several choices")
        }
    }

    /// A state of a pane, a worker or a job. A state this app does not know yet is shown as KOVAN sent it.
    static func state(_ id: String) -> String {
        switch id {
        case "working", "running": return String(localized: "working", comment: "State of an agent. KOVAN: WORKING")
        case "needs you", "blocked": return String(localized: "needs you", comment: "State of an agent that waits for the person. KOVAN: NEEDS YOU")
        case "standby", "idle": return String(localized: "standby", comment: "State of an agent that is ready for new work. KOVAN: STANDBY")
        case "background": return String(localized: "background", comment: "State of an agent that waits while a program that she started runs on. KOVAN: BACKGROUND")
        case "done": return String(localized: "done", comment: "State of an agent whose turn has ended. KOVAN: DONE")
        case "down": return String(localized: "down", comment: "State of a pane whose program has ended. KOVAN: DOWN")
        case "unknown": return String(localized: "unknown", comment: "State that could not be read. KOVAN: UNKNOWN")
        case "waiting": return String(localized: "waiting", comment: "State of an agent that waits for another task. KOVAN: WAITING")
        case "offline": return String(localized: "offline", comment: "State of a worker that cannot be reached. KOVAN: OFFLINE")
        case "assigning": return String(localized: "being given", comment: "State of a handoff that KOVAN is bringing to an agent")
        case "pending": return String(localized: "pending", comment: "State of a handoff nobody has accepted yet")
        case "accepted": return String(localized: "accepted", comment: "State of a handoff")
        case "verified": return String(localized: "verified", comment: "State of a job whose result was checked")
        case "result": return String(localized: "result", comment: "State of a job that has a result to check")
        case "ok": return String(localized: "ok", comment: "Result of a job")
        case "partial": return String(localized: "partial", comment: "Result of a job. KOVAN: PARTIAL")
        case "failed": return String(localized: "failed", comment: "Result of a job")
        case "expired": return String(localized: "expired", comment: "State of a handoff whose time has run out")
        case "orphaned": return String(localized: "orphaned", comment: "State of a job whose worker is gone")
        case "needs_input": return String(localized: "needs an answer", comment: "Result of a job: the worker has a question")
        case "unsent input": return String(localized: "unsent input", comment: "A worker has text in its input box that was not sent")
        case "turn failed": return String(localized: "stopped at an error", comment: "The last turn of an agent ended with an error, and she waits for a person")
        default: return id
        }
    }

    /// The few questions that the computer itself writes, for her tools, in the person's language. An agent's own words
    /// stay as she wrote them.
    static func question(_ title: String) -> String {
        switch title {
        case "Run this command?": return String(localized: "Run this command?", comment: "Claude Code asks to run a shell command")
        case "Write this file?": return String(localized: "Write this file?", comment: "Claude Code asks to write a whole file")
        case "Change this file?": return String(localized: "Change this file?", comment: "Claude Code asks to change part of a file")
        case "Go on with this plan?": return String(localized: "Go on with this plan?", comment: "Claude Code shows a plan and asks")
        case "She asks you something": return String(localized: "She asks you something", comment: "Claude Code asks the person a question of its own")
        default:
            // "Use WebFetch?" and the like: the name of the tool stays as it is.
            let start = "Use " // the host's word, not a text of the app
            guard title.hasPrefix(start), title.hasSuffix("?"), !title.dropFirst(4).dropLast().contains(" ") else { return title }
            let tool = String(title.dropFirst(4).dropLast())
            return String(localized: "Use \(tool)?", comment: "Claude Code asks to use one of its tools. The argument is the name of the tool")
        }
    }

    /// The same word for a cell of the comb, where "sizi bekliyor" does not fit. KOVAN has the short form too.
    static func stateInCell(_ id: String) -> String {
        switch id {
        case "needs you": String(localized: "cell.needsYou", defaultValue: "needs you",
                                 comment: "State word inside a cell of the comb: 67 points wide, so at most 9 letters")
        case "turn failed": String(localized: "cell.stopped", defaultValue: "error",
                                   comment: "State word inside a cell of the comb, at most 9 letters: she has stopped at an error")
        default: state(id)
        }
    }

    /// For VoiceOver, where the dot of an unseen pane has no picture.
    static func spoken(_ look: PaneLook) -> String {
        let word = state(look.word)
        return look.unseen ? String(localized: "\(word), not seen yet", comment: "VoiceOver. The argument is a state, for example done") : word
    }

    /// Capital letters by the rules of the language on the screen: "bitti" becomes BİTTİ, not BITTI.
    static func capitals(_ word: String) -> String { word.uppercased(with: AppLanguage.now.locale) }
}
