import Foundation

/// One answer of `GET /v1/screen`: a pane as a picture, or the word that it is still the same.
public struct PaneScreen: Decodable, Equatable, Sendable {
    public struct Cursor: Decodable, Equatable, Sendable {
        public let x: Int, y: Int
        public let visible: Bool
    }

    public struct Picture: Equatable, Sendable {
        public let size: TerminalSize
        public let cursor: Cursor
        /// How many lines have scrolled away on the computer.
        public let history: Int
        /// The ones of them that this phone has not seen yet, oldest first.
        public let scrolled: [String]
        public let lines: [String]
    }

    public let mark: String
    /// Nil: nothing has changed since the picture with this mark.
    public let picture: Picture?

    enum CodingKeys: String, CodingKey { case mark, unchanged, columns, rows, cursor, history, scrolled, lines }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        mark = try c.decode(String.self, forKey: .mark)
        if (try? c.decodeIfPresent(Bool.self, forKey: .unchanged)) == true {
            picture = nil
            return
        }
        let columns = try c.decode(Int.self, forKey: .columns), rows = try c.decode(Int.self, forKey: .rows)
        guard (1...2000).contains(columns), (1...1000).contains(rows) else {
            throw DecodingError.dataCorruptedError(forKey: .columns, in: c, debugDescription: "size")
        }
        picture = Picture(size: TerminalSize(columns: columns, rows: rows), cursor: try c.decode(Cursor.self, forKey: .cursor),
                          history: try c.decode(Int.self, forKey: .history),
                          scrolled: try c.decodeIfPresent([String].self, forKey: .scrolled) ?? [],
                          lines: try c.decode([String].self, forKey: .lines))
    }
}

extension PaneScreen.Picture {
    /// The picture as bytes for a terminal engine that shows the one before it, or nothing.
    ///
    /// The lines that scrolled away are written first and pushed out at the top by the ones behind them, so the engine
    /// keeps them for looking back. Each line begins with nothing and is erased first: what was there never shines through.
    var bytes: Data {
        var shown = Array(lines.prefix(size.rows))
        while shown.count < size.rows { shown.append("") }
        // Drawn in one go, without a moving cursor, no wrapping at the edge; ESC )0 is for the frames that programs draw.
        var text = "\u{1B}[?2026h\u{1B}[?25l\u{1B}[?7l\u{1B})0\u{1B}[H"
        for (index, line) in (scrolled + shown).enumerated() {
            text += (index == 0 ? "" : "\r\n") + "\u{0F}\u{1B}[0m\u{1B}[2K" + line
        }
        let x = min(max(cursor.x, 0), size.columns - 1) + 1, y = min(max(cursor.y, 0), size.rows - 1) + 1
        text += "\u{0F}\u{1B}[0m\u{1B}[\(y);\(x)H" + (cursor.visible ? "\u{1B}[?25h" : "") + "\u{1B}[?2026l"
        return Data(text.utf8)
    }
}

/// The live terminal of a computer of contract version 1: it shows the pane as it is, and nothing typed goes anywhere.
///
/// It asks for the next picture and the computer answers as soon as there is one. While nobody sees it, it asks for nothing.
public final class ScreenLink: TerminalLink {
    /// Whether somebody looks: set by the screen, read by the loop.
    private final class Eyes: @unchecked Sendable {
        private let lock = NSLock()
        private var open = true
        var areOpen: Bool {
            get { lock.withLock { open } }
            set { lock.withLock { open = newValue } }
        }
    }

    public typealias Read = @Sendable (_ since: String?, _ history: Int?) async throws -> PaneScreen

    public let events: AsyncStream<TerminalEvent>
    private let out: AsyncStream<TerminalEvent>.Continuation
    private let eyes = Eyes()
    private let task: Task<Void, Never>

    /// - Parameter pause: how long it waits before it asks again after a broken line; it grows up to ten times that.
    public init(pause: Duration = .milliseconds(300), patience: Int = 40, read: @escaping Read) {
        let (events, out) = AsyncStream<TerminalEvent>.makeStream()
        (self.events, self.out) = (events, out)
        let task = Task { [eyes] in
            let end = await Self.follow(read, to: out, pause: pause, patience: patience) { eyes.areOpen }
            if let end { out.yield(.ended(end)) }
            out.finish()
        }
        self.task = task
        out.onTermination = { _ in task.cancel() }
    }

    /// Nil: it was closed.
    private static func follow(_ read: Read, to out: AsyncStream<TerminalEvent>.Continuation, pause: Duration, patience: Int,
                               isVisible: @Sendable () -> Bool) async -> TerminalEnd? {
        var mark: String?, history: Int?, size: TerminalSize?, broken = 0
        while !Task.isCancelled {
            guard isVisible() else {
                try? await Task.sleep(for: .milliseconds(150))
                continue
            }
            do {
                let now = try await read(mark, history)
                broken = 0
                mark = now.mark
                guard let picture = now.picture else { continue }
                if size != picture.size {
                    out.yield(.size(picture.size))
                    size = picture.size
                }
                out.yield(.bytes(picture.bytes))
                history = picture.history
            } catch KovanError.server(410, _) {
                return .paneChanged
            } catch KovanError.notFound {
                return .refused(.oldCore)
            } catch KovanError.unauthorized {
                return .revoked
            } catch is CancellationError {
                return nil
            } catch {
                broken += 1
                if broken == 1 { out.yield(.waiting) }
                if broken > patience { return .lost }
                try? await Task.sleep(for: pause * min(broken, 10))
            }
        }
        return nil
    }

    // A watching terminal has no way to the pane, so there is nothing that these could do wrong.
    public func type(_ bytes: Data) async {}
    public func resize(_ size: TerminalSize) async {}
    public func drawn(_ total: Int) async {}

    public func show(_ visible: Bool) async { eyes.areOpen = visible }

    public func close() {
        task.cancel()
        out.finish()
    }
}
