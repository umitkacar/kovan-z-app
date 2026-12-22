import Foundation

/// Orders the results of overlapping reads of one screen (a timer refresh and a pull can overlap).
/// Each request takes a ticket when it starts; a result, success or error, is applied only if no newer
/// ticket was applied before it, so an older reply can never overwrite a newer one.
@MainActor
public final class ReadOrder {
    private var issued = 0
    private var applied = 0

    public init() {}

    public func ticket() -> Int {
        issued += 1
        return issued
    }

    @discardableResult
    public func apply(_ ticket: Int, _ body: () -> Void) -> Bool {
        guard ticket > applied else { return false }
        applied = ticket
        body()
        return true
    }

    /// Applies a read's result in order: `use` gets a success only when it is applied. Returns the applied
    /// result (for RefreshVerdict), or nil when a newer one had already landed.
    public func applied<T>(_ ticket: Int, _ result: Result<T, KovanError>, _ use: (T) -> Void) -> Result<Void, KovanError>? {
        var outcome: Result<Void, KovanError>?
        apply(ticket) {
            switch result {
            case .success(let value): use(value); outcome = .success(())
            case .failure(let e): outcome = .failure(e)
            }
        }
        return outcome
    }
}

/// What a refresh may say about the link, from the results that were really applied. A result that was not
/// applied (a newer one of the same screen had already landed) says nothing: a late old success can never turn a
/// newer failure into "live", and a late old failure can never turn a newer success into "failing".
public enum RefreshVerdict: Equatable, Sendable {
    case unchanged
    case live
    /// Some applied reads succeeded and at least one failed: the error of the first failure.
    case partial(KovanError)
    case failed(KovanError)

    public static func from(applied: [Result<Void, KovanError>]) -> RefreshVerdict {
        var successes = 0
        var failure: KovanError?
        for result in applied {
            switch result {
            case .success: successes += 1
            case .failure(let e): if failure == nil { failure = e }
            }
        }
        switch (successes, failure) {
        case (0, nil): return .unchanged
        case (_, nil): return .live
        case (0, let e?): return .failed(e)
        case (_, let e?): return .partial(e)
        }
    }
}

/// One pairing attempt at a time owns the right to show its code and to save its result. Cancel, or a newer
/// attempt (another link opened), makes every older attempt powerless, so a late approval saves nothing.
@MainActor
public final class PairingAttempts {
    private var current: UUID?
    /// The attempt the person started last and did not cancel. Only its errors are shown, even after it committed
    /// (a failed Keychain save must still be reported).
    private var latest: UUID?
    /// What the pairing screen shows for the running attempt. Cleared at once when an attempt begins or is
    /// cancelled, so attempt A's code or network wait is never shown while attempt B runs.
    public private(set) var shownCode: String?
    public private(set) var waitingForNetwork = false

    public init() {}

    public var inProgress: Bool { current != nil }

    public func begin() -> UUID {
        let id = UUID()
        current = id
        latest = id
        shownCode = nil
        waitingForNetwork = false
        return id
    }

    public func cancel() {
        current = nil
        latest = nil
        shownCode = nil
        waitingForNetwork = false
    }

    /// Shows `code` for attempt `id` only while it is the running attempt.
    @discardableResult
    public func show(code: String, for id: UUID) -> Bool {
        guard isCurrent(id) else { return false }
        shownCode = code
        waitingForNetwork = false
        return true
    }

    /// Marks the running attempt `id` as waiting for local network access.
    @discardableResult
    public func waitForNetwork(for id: UUID) -> Bool {
        guard isCurrent(id) else { return false }
        waitingForNetwork = true
        return true
    }

    /// Clears what the screen shows when attempt `id` ends, unless a newer attempt owns it.
    public func clearShown(for id: UUID) {
        guard latest == id || latest == nil else { return }
        shownCode = nil
        waitingForNetwork = false
    }

    /// May this attempt's error be shown? Yes for the latest, uncancelled attempt (also after its commit);
    /// never for a superseded or cancelled one.
    public func mayReport(_ id: UUID) -> Bool {
        latest == id
    }

    public func isCurrent(_ id: UUID) -> Bool {
        current == id && !Task.isCancelled
    }

    /// Runs `body` only for the current attempt and ends it, so one attempt can commit once.
    @discardableResult
    public func commit(_ id: UUID, _ body: () throws -> Void) rethrows -> Bool {
        guard isCurrent(id) else { return false }
        current = nil
        try body()
        return true
    }

    /// Ends `id` if it is still the current attempt (for example after it failed); never ends a newer one.
    public func finish(_ id: UUID) {
        if current == id { current = nil }
    }
}
