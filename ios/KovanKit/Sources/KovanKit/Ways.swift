import Foundation
import Network

/// Where a computer can be reached. It says nothing about who answers there: that is the certificate's part.
public struct Address: Codable, Hashable, Sendable {
    public enum Kind: Sendable { case wifi, tailscale, other }

    public let host: String
    public let port: Int

    public init(host: String, port: Int) { (self.host, self.port) = (host, port) }

    var url: URL? { serverURL(host: host, port: port) }
    /// "host:port" for display, never locale-formatted.
    public var text: String { displayAddress(host: host, port: port) }

    private var numbers: [UInt8]? {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        let numbers = parts.compactMap { part in part.allSatisfy(\.isASCII) && String(UInt8(part) ?? 0) == part ? UInt8(part) : nil }
        return parts.count == 4 && numbers.count == 4 ? numbers : nil
    }

    public var kind: Kind {
        guard let n = numbers else { return .other }
        if n[0] == 100, (64...127).contains(n[1]) { return .tailscale }
        if n[0] == 10 || (n[0] == 172 && (16...31).contains(n[1])) || (n[0] == 192 && n[1] == 168) { return .wifi }
        return .other
    }

    /// An address that a computer may name for itself: a private one, written plainly. A phone never learns to knock
    /// at a place in the open net.
    var canBeLearned: Bool { kind != .other }
}

/// All ways to one computer and the one that is used now. At home that is the Wi-Fi, outside Tailscale; the person does
/// not have to know.
actor Ways {
    private(set) var addresses: [Address]
    private(set) var current: Address
    private let first: Address
    /// Whether the paired computer, known by its certificate, is there. The second value: how long to wait for it.
    private let answers: @Sendable (Address, Duration) async -> Bool
    private let grace: Duration
    private let accepts: @Sendable (Address) -> Bool
    private var search: Task<Address?, Never>?
    private var listeners: [UUID: AsyncStream<Address>.Continuation] = [:]
    private var monitor: NWPathMonitor?
    private var hasSeenNetwork = false

    init(first: Address, learned: [Address] = [], grace: Duration = .milliseconds(150), accepts: @escaping @Sendable (Address) -> Bool = \.canBeLearned,
         answers: @escaping @Sendable (Address, Duration) async -> Bool) {
        (self.first, current, self.grace, self.accepts, self.answers) = (first, first, grace, accepts, answers)
        addresses = Self.joined(first, learned, accepts)
    }

    deinit { monitor?.cancel() }

    static let most = 4
    static let patience = Duration.seconds(4)
    /// The new way is known: the old one has this long to show that it is still good.
    static let farewell = Duration.milliseconds(1200)

    private static func joined(_ first: Address, _ more: [Address], _ accepts: (Address) -> Bool) -> [Address] {
        var all = [first]
        for one in more where accepts(one) && one.port == first.port && !all.contains(one) && all.count < most { all.append(one) }
        return all
    }

    /// What the computer said about itself just now. The address of the pairing always stays.
    /// A list with nothing usable in it changes nothing.
    func learn(_ named: [Address]) {
        guard named.contains(where: { accepts($0) && $0.port == first.port }) else { return }
        addresses = Self.joined(first, named + (named.contains(current) ? [] : [current]), accepts)
    }

    /// Watches the network of the phone: another network is the moment to look for the way.
    func watch() {
        guard monitor == nil else { return }
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            let isThere = path.status == .satisfied
            Task { await self?.networkChanged(isThere: isThere) }
        }
        monitor.start(queue: DispatchQueue(label: "kovan.ways"))
        self.monitor = monitor
    }

    private func networkChanged(isThere: Bool) async {
        defer { hasSeenNetwork = true } // the state at the start is no change
        if hasSeenNetwork, isThere { await find() }
    }

    /// The same for somebody who only doubts: with one address there is nothing to find.
    func findAnother() async { if addresses.count > 1 { await find() } }

    /// Asks all addresses at the same time and takes the first that answers, with a short grace for the Wi-Fi. Nil: the
    /// computer is not there. One search at a time; whoever asks meanwhile gets the same answer.
    @discardableResult
    func find() async -> Address? {
        if let search { return await search.value }
        let task = Task { await self.look() }
        search = task
        defer { search = nil }
        return await task.value
    }

    private func look() async -> Address? {
        let (old, all, answers, grace) = (current, addresses, answers, grace)
        let heard = await withTaskGroup(of: Address?.self) { group -> [Address] in
            for one in all { group.addTask { await answers(one, Self.patience) ? one : nil } }
            var heard: [Address] = [], timer = false
            // The timer answers with the first address again; it only wakes the loop.
            while let next = await group.next() {
                guard let next else { continue }
                if heard.contains(next) { break }
                heard.append(next)
                if next.kind == .wifi { break }
                if !timer {
                    timer = true
                    group.addTask { try? await Task.sleep(for: grace); return next }
                }
            }
            group.cancelAll()
            return heard
        }
        guard let best = heard.first(where: { $0.kind == .wifi }) ?? heard.first else { return nil }
        if best != old {
            current = best
            // The old way may still be good, for example Tailscale at home: what runs over it runs on.
            if !heard.contains(old), await !answers(old, Self.farewell) { listeners.values.forEach { $0.yield(old) } }
        }
        return best
    }

    /// The addresses that died while another way was found. What waits there will never get an answer.
    func deaths() -> AsyncStream<Address> {
        let id = UUID()
        let (stream, out) = AsyncStream<Address>.makeStream()
        listeners[id] = out
        out.onTermination = { [weak self] _ in Task { await self?.leave(id) } }
        return stream
    }

    private func leave(_ id: UUID) { listeners[id] = nil }
}
