import Foundation

/// The sample hive as a source, so that every screen works before a computer is connected. It keeps the rules of
/// a real one: nothing is typed over a question or into work, and the same message is never taken twice.
/// Everything follows from what the visitor did and what time it is; nothing leaves the phone.
public actor SampleSource: AgentSource {
    static let thinking: TimeInterval = 3
    static let process = "sample.1"

    /// The screens say "Sample" while this one runs: every reply in it is prepared.
    public nonisolated let isSample = true
    public nonisolated let computer = "sample"
    /// Apart from the real talks, and new for each visit: a note of an earlier one would name a message that nobody here knows.
    public nonisolated let memory = TalkMemory(folder: FileManager.default.temporaryDirectory.appending(path: "sample-talk-\(UUID().uuidString)", directoryHint: .isDirectory))

    private struct Said {
        let id: UUID, text: String, at: Date
    }
    private struct Visit {
        var said: [Said] = []
        var answer: (n: Int, at: Date)?
        var opened: Date?
        var composer: [UInt8] = []
        /// The turns the visitor stopped.
        var stopped: Set<String> = []
    }

    private let script: SampleScript
    private let language: SampleScript.Language
    private var agents: [SampleScript.Agent]
    /// Those the visitor has ended. Their places stay empty, so that nobody else gets their names.
    private var gone: Set<String> = []
    private var begun: [UUID: String] = [:]
    static let most = 8
    private let start: Date
    private let now: @Sendable () -> Date
    private var visits: [String: Visit] = [:]
    /// Of all agents: what became of a message does not change when its agent is gone.
    private var results: [UUID: SayResult] = [:]
    private var answered: Set<UUID> = []
    /// Files that the visitor has taken out of a talk.
    private var takenOut: Set<String> = []

    /// `extras`: also the ended agent, the one without a talk and the cut text, for tests and pictures.
    public init(_ script: SampleScript, language: SampleScript.Language, extras: Bool = false,
                now: @escaping @Sendable () -> Date = { Date() }) {
        self.script = script
        self.language = language
        self.now = now
        agents = script.agents + (extras ? script.extras : [])
        start = now()
    }

    // MARK: What the screens ask

    public func read() async throws -> AgentReading {
        let moment = now()
        let panes = agents.enumerated().filter { !gone.contains($1.name) }.map { index, agent in pane(agent, "%\(index + 1)", at: moment) }
        return AgentReading(sessions: [SessionGroup(session: script.computer[language], panes: panes)],
                            inbox: try inbox(panes, at: moment))
    }

    public func talk(with id: AgentID, _ part: TalkPart) async throws -> TalkPage {
        guard let agent = agent(id), agent.hasTalk else { throw TalkError.noTalk }
        let items = items(of: agent, at: now()), doing = doing(of: agent, at: now())
        let source = "sample.\(agent.name)"
        func page(_ items: ArraySlice<TalkItem>, cursor: String? = nil) -> TalkPage {
            TalkPage(source: source, cursor: items.last?.id ?? cursor ?? "", items: Array(items), more: false, doing: doing,
                     given: gifts(of: agent).map(\.file))
        }
        switch part {
        case .latest: return page(items[...])
        case .newer(let after):
            guard let index = items.firstIndex(where: { $0.id == after }) else { throw TalkError.changed }
            return page(items[(index + 1)...], cursor: after)
        case .older(let before):
            guard let index = items.firstIndex(where: { $0.id == before }) else { throw TalkError.changed }
            return page(items[..<index])
        }
    }

    public func say(_ text: String, to id: AgentID, id message: UUID) async -> SayResult { take(text, to: id, message) }

    private func take(_ text: String, to id: AgentID, _ message: UUID) -> SayResult {
        if let known = results[message] { return known }
        guard let agent = agent(id) else { return .agentEnded }
        // A line break is part of a message; any other control character would be a key.
        guard text.utf8.count <= 16_384,
              !text.unicodeScalars.contains(where: { $0.properties.generalCategory == .control && $0 != "\n" && $0 != "\t" }) else { return .badText }
        let result = refusal(agent, at: now())
        // Only what was typed is kept: a message that waited may go later under its own id.
        if result == .sent {
            visits[agent.name, default: Visit()].said.append(Said(id: message, text: text, at: now()))
            results[message] = result
        }
        return result
    }

    /// What she has given, named as a computer names it: the same at every reading.
    private func gifts(of agent: SampleScript.Agent) -> [(file: GivenFile, data: Data)] {
        agent.gives.enumerated().map { index, gift in
            let data = Data(gift.text[language].utf8), id = String(Fingerprint.sha256Hex(Data("\(agent.name).\(index)".utf8)).prefix(32))
            return (GivenFile(id: id, name: gift.name[language], kind: .text, size: data.count, sha256: Fingerprint.sha256Hex(data),
                              at: start - TimeInterval(gift.agoS)), data)
        }.filter { !takenOut.contains($0.file.id) }
    }

    public func given(_ file: GivenFile) async -> GivenResult {
        agents.flatMap { gifts(of: $0) }.first { $0.file.id == file.id }.map { .here($0.data) } ?? .gone
    }

    public func forgetGiven(_ id: String) async -> Bool {
        takenOut.insert(id)
        return true
    }

    public func answer(_ n: Int, to hash: String, of id: AgentID, id message: UUID) async -> AnswerResult {
        if answered.contains(message) { return .sent }
        guard let agent = agent(id) else { return .agentEnded }
        guard question(of: agent, at: now())?.hash == hash else { return .questionChanged }
        guard answer(n, to: id, hash: hash) else { return .notPossible }
        answered.insert(message)
        return .sent
    }

    public func stop(_ turn: String, of id: AgentID, id message: UUID) async -> StopResult {
        guard let agent = agent(id) else { return .over }
        if visits[agent.name]?.stopped.contains(turn) == true { return .stopped }
        guard self.turn(of: agent, at: now()) == turn else { return .over }
        visits[agent.name, default: Visit()].stopped.insert(turn)
        return .stopped
    }

    public func projects() async throws -> [Project] {
        script.projects.map { folder in
            Project(id: folder.name, name: folder.name, place: folder.place, agents: begun.values.count { $0.hasPrefix(folder.name) }, last: nil, asks: folder.asks)
        }
    }

    /// Who has finished or asked, from the talks of the script and of this visit. As with a real computer, only Claude Code tells it.
    public func happened(after cursor: String?) async throws -> HappenedReading {
        let moment = now(), session = script.computer[language]
        let rows = agents.enumerated().compactMap { index, agent -> Happened.Row? in
            guard agent.program == "Claude Code", !gone.contains(agent.name), let last = items(of: agent, at: moment).last?.at else { return nil }
            let state = state(of: agent, at: moment).state
            guard state == .done || state == .blocked else { return nil }
            return Happened.Row(name: agent.name, session: session, pane: "%\(index + 1)", agent: AgentID(pin: Self.pin(agent), process: Self.process),
                                finished: state == .done ? 1 : 0, asked: state == .blocked ? 1 : 0,
                                lastFinished: state == .done ? last : nil, lastAsked: state == .blocked ? last : nil)
        }
        return HappenedReading(happened: Happened(rows: rows.sorted { ($0.latest ?? start) > ($1.latest ?? start) }, cursor: "sample", since: moment - 86_400), at: moment)
    }

    public func begin(in project: String, id: UUID) async -> BeginResult {
        func named(_ name: String) -> BeginResult { .began(.init(name: name, pin: "sample.\(name)", process: Self.process)) }
        if let known = begun[id] { return gone.contains(known) ? .began(nil) : named(known) }
        guard script.projects.contains(where: { $0.name == project }) else { return .noProject }
        guard begun.values.count(where: { !gone.contains($0) }) < Self.most else { return .tooMany }
        var agent = script.newcomer
        let same = begun.values.count { $0 == project || $0.hasPrefix(project + "-") }
        agent.name = same == 0 ? project : "\(project)-\(same + 1)"
        agents.append(agent)
        begun[id] = agent.name
        return named(agent.name)
    }

    public func close(_ id: AgentID, seen: String, id message: UUID) async -> CloseResult {
        guard let agent = agent(id) else { return .ended }
        guard Self.closes(agent) else { return .notPossible }
        guard word(of: agent, at: now()) == seen else { return .movedOn }
        if visits[agent.name]?.composer.isEmpty == false { return .draft }
        gone.insert(agent.name)
        return .closed
    }

    private func word(of agent: SampleScript.Agent, at moment: Date) -> String {
        "\(state(of: agent, at: moment).state.rawValue).\(lastTurn(of: agent))"
    }

    public func changes(of id: AgentID) async throws -> Changes {
        guard let agent = agent(id) else { throw ChangesError.gone }
        guard let prepared = script.changes[agent.name] else { throw ChangesError.noRepository }
        return prepared.list
    }

    public func change(_ file: ChangedFile.ID, of id: AgentID) async throws -> Change {
        guard let agent = agent(id) else { throw ChangesError.gone }
        guard let change = script.changes[agent.name]?.files.first(where: { $0.file.id == file }) else { throw ChangesError.noChange }
        return change
    }

    private static func closes(_ agent: SampleScript.Agent) -> Bool { agent.program == "Claude Code" && agent.refusal == nil }

    /// Answers the question with this hash. False when it is not the one that stands there now.
    @discardableResult
    public func answer(_ n: Int, to id: AgentID, hash: String) -> Bool {
        guard let agent = agent(id), question(of: agent, at: now())?.hash == hash,
              agent.question?.outcome(of: n) != nil else { return false }
        visits[agent.name, default: Visit()].answer = (n, now())
        return true
    }

    public func terminal(of id: AgentID, size: TerminalSize, asShell: Bool) async throws -> any TerminalLink {
        guard let agent = agent(id) else { throw KovanError.notFound }
        if visits[agent.name]?.opened == nil { visits[agent.name, default: Visit()].opened = now() }
        return SampleTerminalLink(source: self, agent: id, ended: agent.state == .down)
    }

    // MARK: Now

    private func agent(_ id: AgentID) -> SampleScript.Agent? {
        guard id.process == Self.process else { return nil }
        return agents.first { Self.pin($0) == id.pin && !gone.contains($0.name) }
    }

    private static func pin(_ agent: SampleScript.Agent) -> String { "sample.\(agent.name)" }

    /// The outcome that is running or over: the answer to her question, or the end of her work.
    private func outcome(of agent: SampleScript.Agent) -> (SampleScript.Outcome, begins: Date, ends: Date)? {
        if let answer = visits[agent.name]?.answer, let outcome = agent.question?.outcome(of: answer.n) {
            return (outcome, answer.at, answer.at + Self.thinking)
        }
        if let outcome = agent.finishes {
            let end = start + TimeInterval(outcome.afterS ?? 0)
            return (outcome, end, end)
        }
        return nil
    }

    /// The name of what she does or did last: a message, an answer, or the work she began with.
    private func lastTurn(of agent: SampleScript.Agent) -> String {
        if let last = visits[agent.name]?.said.last { return "said.\(last.id)" }
        return visits[agent.name]?.answer == nil ? "work" : "answer"
    }

    private func wasStopped(_ agent: SampleScript.Agent) -> Bool {
        visits[agent.name]?.stopped.contains(lastTurn(of: agent)) == true
    }

    private func turn(of agent: SampleScript.Agent, at moment: Date) -> String? {
        state(of: agent, at: moment).state == .working ? lastTurn(of: agent) : nil
    }

    private func state(of agent: SampleScript.Agent, at moment: Date) -> (state: PaneState, task: String) {
        if wasStopped(agent) { return (.idle, visits[agent.name]?.said.last?.text ?? agent.task[language]) }
        if let last = visits[agent.name]?.said.last {
            return (moment < last.at + Self.thinking ? .working : .done, last.text)
        }
        guard let (outcome, begins, ends) = outcome(of: agent), moment >= begins else {
            return (agent.state, agent.task[language])
        }
        return moment < ends ? (.working, agent.task[language]) : (outcome.state, outcome.task[language])
    }

    private func question(of agent: SampleScript.Agent, at moment: Date) -> Question? {
        guard let question = agent.question, visits[agent.name]?.answer == nil else { return nil }
        return Question(hash: "\(Self.pin(agent)).question", title: question.title[language], command: question.command,
                        choices: question.choices.map { choice in
                            Question.Choice(n: choice.n, label: choice.label[language], role: .init(rawValue: choice.role) ?? .other)
                        })
    }

    private func refusal(_ agent: SampleScript.Agent, at moment: Date) -> SayResult {
        switch agent.refusal {
        case "agent_ended": return .agentEnded
        case .some: return .notReady(.unknown)
        case nil: break
        }
        switch state(of: agent, at: moment).state {
        case .idle, .done: return visits[agent.name]?.composer.isEmpty == false ? .notReady(.draft) : .sent
        case .blocked: return .notReady(.question)
        case .working: return .notReady(.working)
        case .down: return .agentEnded
        case .unknown: return .notReady(.unknown)
        }
    }

    private func pane(_ agent: SampleScript.Agent, _ id: String, at moment: Date) -> Pane {
        let (state, task) = state(of: agent, at: moment)
        let program = ["Claude Code": "claude", "Codex": "codex"][agent.program]
        return Pane(id: id, name: agent.name, window: agent.name, agent: program, state: state,
                    attention: state == .blocked, task: task,
                    reach: AgentReach(agent: AgentID(pin: Self.pin(agent), process: Self.process), talk: agent.hasTalk,
                                      question: question(of: agent, at: moment), turn: turn(of: agent, at: moment), moment: word(of: agent, at: moment), closes: Self.closes(agent), folder: script.projects.first { agent.name.hasPrefix($0.name) }?.place,
                                      doneMS: state == .done ? items(of: agent, at: moment).last.map { Int64($0.at.timeIntervalSince1970 * 1000) } : nil))
    }

    private func items(of agent: SampleScript.Agent, at moment: Date) -> [TalkItem] {
        var items = agent.talk.enumerated().map { index, line in
            item(line, id: "\(agent.name).\(index)", at: start - TimeInterval(line.agoS))
        }
        let stopped = visits[agent.name]?.stopped ?? []
        if let (outcome, _, ends) = outcome(of: agent), !stopped.contains(visits[agent.name]?.answer == nil ? "work" : "answer") {
            items += outcome.talk.enumerated().map { index, line in item(line, id: "\(agent.name).then.\(index)", at: ends) }
        }
        for said in visits[agent.name]?.said ?? [] {
            items.append(TalkItem(id: "\(agent.name).me.\(said.id)", at: said.at, who: .me, body: .text(said.text, cut: false), said: said.id))
            if let reply = agent.reply, !stopped.contains("said.\(said.id)") {
                items.append(TalkItem(id: "\(agent.name).re.\(said.id)", at: said.at + Self.thinking, who: .agent, body: .text(reply[language], cut: false)))
            }
        }
        // Already in order: a message goes only when nothing else is running.
        return items.filter { $0.at <= moment }
    }

    /// The work that her script will finish.
    private func doing(of agent: SampleScript.Agent, at moment: Date) -> TalkWork? {
        guard state(of: agent, at: moment).state == .working, let outcome = agent.finishes,
              let work = outcome.talk.lazy.compactMap(\.work).first else { return nil }
        return TalkWork(read: work.read, edited: work.edited, ran: work.ran, other: work.other,
                        steps: work.steps.map { .init(tool: $0.tool, title: $0.title[language]) })
    }

    private func item(_ line: SampleScript.Line, id: String, at date: Date) -> TalkItem {
        let body: TalkItem.Body
        if let work = line.work {
            body = .work(TalkWork(read: work.read, edited: work.edited, ran: work.ran, other: work.other,
                                  steps: work.steps.map { .init(tool: $0.tool, title: $0.title[language], ok: true) }))
        } else {
            body = .text(line.text?[language] ?? "", cut: line.isCut)
        }
        return TalkItem(id: id, at: date, who: line.who == .me ? .me : .agent, body: body)
    }

    private func inbox(_ panes: [Pane], at moment: Date) throws -> InboxReport {
        let waiting = panes.filter { $0.state == .blocked || $0.state == .done }
        let ms = { (date: Date) in Int64(date.timeIntervalSince1970 * 1000) }
        let items: [[String: Any]] = waiting.map { pane in
            let agent = agents.first { $0.name == pane.name }
            let last = agent.flatMap { items(of: $0, at: moment).last?.at } ?? start
            return ["kind": "pane", "state": pane.state.rawValue, "session": script.computer[language], "id": pane.id,
                    "name": pane.name, "window": pane.window, "task": pane.task ?? "", "age_ms": max(0, ms(moment) - ms(last))]
        }
        let report: [String: Any] = ["captured_ms": ms(moment), "items": items, "complete": true, "errors": [String](),
                                     "working": panes.filter { $0.state == .working }.count,
                                     "idle": panes.filter { $0.state == .idle }.count, "unknown": 0]
        return try JSONDecoder().decode(InboxReport.self, from: JSONSerialization.data(withJSONObject: report))
    }

    // MARK: Her terminal

    func frame(of id: AgentID) -> SampleTerminal.Frame {
        guard let agent = agent(id) else { return .init() }
        let moment = now(), visit = visits[agent.name] ?? Visit()
        let terminal = SampleTerminal(agent, in: script, language: language)
        // What she printed by herself comes before everything that followed: once something did, it is complete.
        let isOver = !visit.said.isEmpty || outcome(of: agent).map { moment >= $0.begins } ?? false
        var frame = terminal.frame(at: isOver ? .greatestFiniteMagnitude : moment.timeIntervalSince(visit.opened ?? moment))
        if isOver { frame.moving = "" }
        let clear = SampleTerminal.clearLine
        func prints(_ line: TalkItem) {
            switch line.body {
            case .text(let text, _):
                let shown = text.replacingOccurrences(of: "\n", with: "\r\n")
                frame.printed += line.who == .me ? "\(clear)\u{1B}[2m> \(shown)\u{1B}[0m\r\n" : "\(clear)● \(shown)\r\n"
            case .work(let work):
                for step in work.steps { frame.printed += "\(clear)● \u{1B}[1m\(step.tool)\u{1B}[0m(\(step.title))\r\n" }
            case .other: break // the script has none
            }
        }
        if let answer = visit.answer, let label = agent.question?.choices.first(where: { $0.n == answer.n })?.label[language] {
            frame.printed += "\(clear)\u{1B}[2m> \(label)\u{1B}[0m\r\n"
        }
        // What was said before the visit is in her talk, not on this screen.
        items(of: agent, at: moment).dropFirst(agent.talk.count).forEach(prints)
        if !visit.composer.isEmpty { frame.moving = "\(clear)> \(String(decoding: visit.composer, as: UTF8.self))" }
        return frame
    }

    /// Keys of the visitor. A number answers her question; a line with Enter is a message.
    func type(_ bytes: Data, to id: AgentID) {
        guard let agent = agent(id), bytes.first != 0x1B || bytes.count == 1 else { return } // arrows and the engine's own answers
        for byte in bytes {
            if let question = question(of: agent, at: now()) {
                switch byte {
                case 0x0D: answer(1, to: id, hash: question.hash)
                case 0x1B: answer(question.choices.last { $0.role == .deny }?.n ?? 0, to: id, hash: question.hash)
                default: answer(Int(byte) - 0x30, to: id, hash: question.hash)
                }
                return // the rest of a paste was not meant for what comes next
            }
            var composer = visits[agent.name]?.composer ?? []
            switch byte {
            case 0x0D:
                let text = String(decoding: composer, as: UTF8.self)
                visits[agent.name]?.composer = []
                if text.isEmpty { continue }
                // She works: the line stays where it is, as in a real one.
                if take(text, to: id, UUID()) != .sent { visits[agent.name]?.composer = composer }
                continue
            case 0x7F:
                while let last = composer.popLast(), last & 0xC0 == 0x80 {}
            case 0x20...0x7E, 0x80...0xFF:
                if refusal(agent, at: now()) != .agentEnded, composer.count < 4096 { composer.append(byte) }
            default: continue
            }
            visits[agent.name, default: Visit()].composer = composer
        }
    }
}

/// One open sample terminal. It sends only what changed.
final class SampleTerminalLink: TerminalLink, @unchecked Sendable {
    let events: AsyncStream<TerminalEvent>
    private let out: AsyncStream<TerminalEvent>.Continuation
    private let source: SampleSource
    private let agent: AgentID
    private let state = NSLock()
    private var visible = true, again = true
    private var clock: Task<Void, Never>?

    init(source: SampleSource, agent: AgentID, ended: Bool) {
        self.source = source
        self.agent = agent
        (events, out) = AsyncStream.makeStream()
        let clock = Task { [weak self, source, agent, out] in
            out.yield(.opened)
            var shown = SampleTerminal.Frame()
            while !Task.isCancelled {
                let next = await source.frame(of: agent)
                guard let (visible, again) = self?.turn() else { return }
                if again {
                    // From an empty screen: also after a new size, as a real one draws it.
                    out.yield(.bytes(Data("\u{1B}[H\u{1B}[2J".utf8) + Data(next.bytes(after: .init()))))
                } else if next != shown {
                    out.yield(.bytes(Data(next.bytes(after: shown))))
                }
                shown = next
                if ended {
                    out.yield(.ended(.agentEnded))
                    out.finish()
                    return
                }
                try? await Task.sleep(for: visible ? .milliseconds(100) : .seconds(2))
            }
        }
        state.withLock { self.clock = clock }
    }

    deinit { close() }

    private func turn() -> (visible: Bool, again: Bool) {
        state.withLock { defer { again = false }; return (visible, again) }
    }

    func type(_ bytes: Data) async { await source.type(bytes, to: agent) }
    func resize(_ size: TerminalSize) async { state.withLock { again = true } }
    func show(_ visible: Bool) async { state.withLock { self.visible = visible } }
    func drawn(_ total: Int) async {}
    func close() {
        state.withLock { clock }?.cancel()
        out.finish()
    }
}
