@testable import KovanKit
import XCTest

final class WaysTests: XCTestCase {
    /// A net written down: how long the computer takes to answer at an address, or nothing at all.
    private actor Net {
        var delays: [Address: Duration]
        private(set) var asked: [Address] = []
        init(_ delays: [Address: Duration]) { self.delays = delays }
        func set(_ delays: [Address: Duration]) { self.delays = delays }
        func ask(_ address: Address, _ patience: Duration) async -> Bool {
            asked.append(address)
            let delay = delays[address]
            try? await Task.sleep(for: min(delay ?? patience, patience))
            return !Task.isCancelled && delay.map { $0 < patience } ?? false
        }
    }

    private let home = Address(host: "192.168.1.20", port: 8765), tail = Address(host: "100.64.0.7", port: 8765)
    private func ways(_ net: Net, first: Address? = nil) -> Ways {
        Ways(first: first ?? home, learned: [home, tail]) { await net.ask($0, $1) }
    }

    func testOutsideTheOtherWayIsTakenSoon() async {
        let ways = ways(Net([tail: .milliseconds(80)])), start = ContinuousClock.now
        let deaths = await ways.deaths()
        let found = await ways.find()
        XCTAssertEqual(found, tail)
        let now = await ways.current
        XCTAssertEqual(now, tail)
        for await gone in deaths { XCTAssertEqual(gone, home); break }
        XCTAssertLessThan(start.duration(to: .now), .seconds(3), "what waits on the old way must know within three seconds")
    }

    func testAtHomeTheWiFiIsPreferredAndTheOldWayLivesOn() async {
        // Whether Tailscale answers before the Wi-Fi or after it.
        for net in [Net([tail: .milliseconds(5), home: .milliseconds(60)]), Net([tail: .milliseconds(60), home: .milliseconds(5)])] {
            let ways = ways(net, first: tail)
            let deaths = await ways.deaths()
            let found = await ways.find()
            XCTAssertEqual(found, home)
            let heard = Task { for await gone in deaths { return Optional(gone) }; return nil }
            try? await Task.sleep(for: .milliseconds(200))
            heard.cancel()
            let gone = await heard.value
            XCTAssertNil(gone, "Tailscale still answers: an open terminal on it stays")
        }
    }

    func testASlowWiFiDoesNotHoldUpTheOther() async {
        let ways = ways(Net([tail: .milliseconds(5), home: .milliseconds(900)])), start = ContinuousClock.now
        let deaths = await ways.deaths()
        let found = await ways.find()
        XCTAssertEqual(found, tail)
        _ = deaths
        XCTAssertLessThan(start.duration(to: .now), .seconds(2))
    }

    func testNobodyThereChangesNothing() async {
        let net = Net([:]), ways = Ways(first: home, learned: [tail]) { address, _ in await net.ask(address, .milliseconds(50)) }
        let found = await ways.find()
        XCTAssertNil(found)
        let now = await ways.current
        XCTAssertEqual(now, home)
    }

    func testManyWhoLookMakeOneSearch() async {
        let net = Net([home: .milliseconds(100)]), ways = ways(net)
        await withTaskGroup(of: Void.self) { group in for _ in 0..<5 { group.addTask { await ways.find() } } }
        let asked = await net.asked
        XCTAssertEqual(asked.count, 2)
    }

    func testOnlyPrivateAddressesOnThePairedPortAreLearned() async {
        let ways = Ways(first: home) { _, _ in false }
        let strange = ["8.8.8.8", "computer.example", "0.0.0.0", "127.0.0.1", "192.168.1", "192.168.01.5", "172.32.0.1", "100.128.0.1", "169.254.1.1", "::1", ""]
        await ways.learn(strange.map { Address(host: $0, port: 8765) } + [Address(host: "10.0.0.7", port: 22)])
        var known = await ways.addresses
        XCTAssertEqual(known, [home], "a list with nothing usable changes nothing")
        await ways.learn([tail, Address(host: "8.8.8.8", port: 8765), Address(host: "10.0.0.7", port: 22)])
        known = await ways.addresses
        XCTAssertEqual(known, [home, tail])
        await ways.learn([])
        known = await ways.addresses
        XCTAssertEqual(known, [home, tail])
        await ways.learn((1...9).map { Address(host: "10.0.0.\($0)", port: 8765) })
        known = await ways.addresses
        XCTAssertEqual(known.count, Ways.most)
        XCTAssertEqual(known[0], home, "the address of the pairing always stays")
        XCTAssertEqual([home, tail, Address(host: "172.16.0.1", port: 1), Address(host: "example.org", port: 1)].map(\.kind), [.wifi, .tailscale, .wifi, .other])
    }

    func testAPairingKeepsWhatItLearnedAndAnOldOneIsStillRead() throws {
        let offer = PairingOffer(host: home.host, port: home.port, fp: "ab", code: "c", name: nil)
        let pairing = Pairing(offer: offer, token: "", deviceID: "d", serverName: "n", key: Data("k".utf8)).knowing([home, tail])
        XCTAssertEqual(pairing.learned, [tail])
        XCTAssertEqual(try JSONDecoder().decode(Pairing.self, from: JSONEncoder().encode(pairing)), pairing)
        let old = #"{"host":"192.168.1.20","port":8765,"fp":"ab","token":"","deviceID":"d","name":"n","key":"aw=="}"#
        let read = try JSONDecoder().decode(Pairing.self, from: Data(old.utf8))
        XCTAssertNil(read.learned)
        XCTAssertTrue(read.canType)
    }

    func testTheAddressesStandInTheEnvelope() throws {
        func read(_ more: String) throws -> Envelope<[String]> { try JSONDecoder().decode(Envelope<[String]>.self, from: Data((#"{"version":2,"data":[]"# + more + "}").utf8)) }
        XCTAssertEqual(try read(#","addresses":[{"host":"100.64.0.7","port":8765}]"#).addresses, [tail])
        XCTAssertNil(try read("").addresses)
        XCTAssertNil(try read(#","addresses":"here""#).addresses, "a strange list hides no reading")
    }
}
