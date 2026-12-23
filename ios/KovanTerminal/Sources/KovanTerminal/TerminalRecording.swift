import Foundation

/// A recorded view: the bytes KOVAN sent and when. For tests, the sample hive and pictures of the app.
public struct TerminalRecording: Decodable, Sendable {
    public struct Chunk: Decodable, Sendable {
        /// Milliseconds since the view was opened.
        public let at: Int
        public let bytes: Data

        public init(from decoder: Decoder) throws {
            var list = try decoder.unkeyedContainer()
            at = try list.decode(Int.self)
            bytes = try list.decode(Data.self)   // base64
        }
    }

    public let columns: Int
    public let rows: Int
    public let chunks: [Chunk]

    /// Shows the whole recording at once.
    @MainActor
    public func feed(_ engine: some TerminalEngine) {
        engine.resize(columns: columns, rows: rows)
        for chunk in chunks { engine.feed(chunk.bytes) }
    }
}
