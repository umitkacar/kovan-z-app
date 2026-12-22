import Foundation

/// A refresh can outlive the selected project or overlap a pull to refresh.
public struct FlowSelection {
    public private(set) var report: FlowReport?
    public private(set) var project = ""
    private var latest: UUID?

    public init() {}

    public mutating func begin(_ name: String) -> UUID {
        if project != name { report = nil }
        project = name
        let id = UUID()
        latest = id
        return id
    }

    public func isCurrent(_ id: UUID, selected: String) -> Bool {
        latest == id && project == selected
    }

    @discardableResult
    public mutating func receive(_ value: FlowReport?, id: UUID, selected: String) -> Bool {
        guard isCurrent(id, selected: selected) else { return false }
        if let value, value.project != selected { return false }
        report = value
        return true
    }
}
