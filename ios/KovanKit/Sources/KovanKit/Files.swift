import Foundation
import ImageIO
import UniformTypeIdentifiers

/// What a computer takes, in bytes for each kind, and how many files go with one message. It says so itself.
public struct FileLimits: Decodable, Equatable, Sendable {
    public let limits: [String: Int]
    public let withWords: Int
    /// A new task takes them too. An older computer would start the task without them and not say so.
    public let withTasks: Bool
    enum CodingKeys: String, CodingKey { case limits, withWords = "with_words", withTasks = "with_tasks" }

    public init(limits: [String: Int], withWords: Int, withTasks: Bool = false) {
        (self.limits, self.withWords, self.withTasks) = (limits, withWords, withTasks)
    }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        limits = try c.decode([String: Int].self, forKey: .limits)
        withWords = try c.decode(Int.self, forKey: .withWords)
        withTasks = (try? c.decode(Bool.self, forKey: .withTasks)) ?? false
    }
    /// Nil: this computer does not take the kind.
    public func largest(_ kind: FileKind) -> Int? { limits[kind.rawValue] }
}

public enum FileKind: String, Codable, Sendable {
    case jpeg, png, pdf, text
    /// It is not on the computer any more.
    case gone
    /// A kind of tomorrow.
    case other

    public init(from decoder: Decoder) throws { self = FileKind(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .other }
    public var isPicture: Bool { self == .jpeg || self == .png }
}

/// A file that the computer has. The phone keeps its name and its id, never its bytes.
public struct SentFile: Codable, Equatable, Identifiable, Sendable {
    public let id: UUID
    public let name: String
    public let kind: FileKind
    public init(id: UUID, name: String, kind: FileKind) { (self.id, self.name, self.kind) = (id, Display.seen(name), kind) }
}

/// What became of a file on its way.
public enum PutResult: Equatable, Sendable {
    case there(SentFile)
    /// Nothing was kept.
    case tooLong, wrongKind, noRoom, notAllowed, clock
    /// The photo still said where it was taken.
    case hasPlace
    /// Another file is on its way to this computer. The same one may be sent again in a moment.
    case busy
    /// The line broke, or other bytes arrived than were signed. The same id with the same bytes is the same file.
    case noAnswer

    /// The same file can pass later. A file that is too large, or of a kind that nobody takes, never does.
    var mayPassLater: Bool {
        switch self {
        case .noAnswer, .busy, .noRoom, .clock: return true
        case .there, .tooLong, .wrongKind, .hasPlace, .notAllowed: return false
        }
    }
}

/// Makes a file ready on the phone, before anything leaves it.
public enum FileForm {
    /// At most this long on the longer side: more, and the agent sees no more of it.
    public static let longestSide = 2000

    /// The picture drawn anew as a JPEG. Nothing is taken over from the old file but what the eye sees: no place, no
    /// time, no camera. Nil when it is no picture.
    public static func photo(_ data: Data) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                  kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
                  kCGImageSourceThumbnailMaxPixelSize: longestSide, kCGImageSourceShouldCacheImmediately: true,
              ] as [CFString: Any] as CFDictionary) else { return nil }
        let out = NSMutableData()
        guard let target = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(target, image, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
        return CGImageDestinationFinalize(target) ? out as Data : nil
    }

    /// A picture to look at on the phone, with at most so many dots: a small file can say that it is as large as a wall.
    public static func picture(_ data: Data, dots: Double = 16_000_000) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let its = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = its[kCGImagePropertyPixelWidth] as? Double, let height = its[kCGImagePropertyPixelHeight] as? Double,
              width >= 1, height >= 1, width * height <= 200_000_000 else { return nil }
        let longest = max(width, height) * min(1, (dots / (width * height)).squareRoot())
        return CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: max(1, Int(longest)), kCGImageSourceShouldCacheImmediately: true,
        ] as [CFString: Any] as CFDictionary)
    }

    /// What leaves the phone. Every picture is drawn anew, wherever it was chosen and whatever its form (an iPhone
    /// writes HEIC, which no computer takes): so none keeps its place. Nil: nothing that can be sent.
    public static func ready(_ data: Data, isPhoto: Bool) -> (data: Data, kind: FileKind)? {
        let kind = kind(of: data)
        if !isPhoto, let kind, !kind.isPicture { return (data, kind) }
        return photo(data).map { ($0, .jpeg) }
    }

    /// By the bytes, never by the name. Nil: none that a computer takes.
    public static func kind(of data: Data) -> FileKind? {
        if data.starts(with: [0xFF, 0xD8, 0xFF]) { return .jpeg }
        if data.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) { return .png }
        if data.starts(with: Data("%PDF-".utf8)) { return .pdf }
        guard !data.isEmpty, !data.contains(0), String(data: data, encoding: .utf8) != nil else { return nil }
        return .text
    }
}
