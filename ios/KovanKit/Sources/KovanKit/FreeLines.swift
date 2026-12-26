import Foundation

/// So many calls go to one computer at once, and whoever comes later waits here and not in the session: there a call lies signed already, and
/// the computer takes a tap for two seconds only.
actor FreeLines {
    private var free: Int
    private var waiting: [(id: UUID, isFirst: Bool, goes: CheckedContinuation<Void, Error>)] = []

    init(_ count: Int) { free = count }

    /// `send` begins when there is a line for it, and signs there. `first`: before all others that wait, and behind those that are first too.
    nonisolated func hold<T: Sendable>(first: Bool = false, _ send: @Sendable () async throws -> T) async throws -> T {
        try await take(first)
        do {
            let answer = try await send()
            await give()
            return answer
        } catch {
            await give()
            throw error
        }
    }

    private func take(_ first: Bool) async throws {
        guard free == 0 else {
            free -= 1
            return
        }
        let id = UUID()
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (goes: CheckedContinuation<Void, Error>) in
                if Task.isCancelled { return goes.resume(throwing: KovanError.unreachable("cancelled")) }
                waiting.insert((id, first, goes), at: first ? waiting.firstIndex { !$0.isFirst } ?? waiting.endIndex : waiting.endIndex)
            }
        } onCancel: {
            Task { await self.leave(id) }
        }
    }

    private func give() {
        if waiting.isEmpty { free += 1 } else { waiting.removeFirst().goes.resume() }
    }

    /// Not when the line was given to it meanwhile: then it goes, finds that it is cancelled, and gives the line back.
    private func leave(_ id: UUID) {
        guard let place = waiting.firstIndex(where: { $0.id == id }) else { return }
        waiting.remove(at: place).goes.resume(throwing: KovanError.unreachable("cancelled"))
    }
}
