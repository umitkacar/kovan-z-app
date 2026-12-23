/// A voice that can read an answer aloud, as the phone lists it.
public struct SpeakingVoice: Equatable, Sendable {
    public let id: String
    public let language: String
    public let quality: Int

    public init(id: String, language: String, quality: Int) {
        (self.id, self.language, self.quality) = (id, language, quality)
    }

    /// The phone lists the voices of other apps too, and whoever reads an answer aloud gets the whole of it. The person has
    /// chosen nobody for that, so only the phone's own voices count, however good another one is.
    var isThePhonesOwn: Bool { id.hasPrefix("com.apple.") }

    /// The best one of its own for `language`, such as tr-TR; without one, the best of the same language elsewhere. Nil: nobody reads.
    public static func best(of voices: [SpeakingVoice], for language: String) -> SpeakingVoice? {
        func main(_ tag: String) -> Substring { tag.prefix { $0 != "-" && $0 != "_" } }
        let own = voices.filter { $0.isThePhonesOwn && main($0.language) == main(language) }
        let exact = own.filter { $0.language == language }
        return (exact.isEmpty ? own : exact).max { $0.quality < $1.quality }
    }
}
