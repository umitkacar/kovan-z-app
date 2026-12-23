import Foundation

/// Launch arguments that stop one clock of the hive, to measure what each of them costs on a phone:
/// `-measure.stopHeader YES`, `-measure.stopComb YES`. Read once at launch; nothing in the app sets them.
enum MeasuringSwitch {
    static let stopsHeader = on("measure.stopHeader")
    static let stopsComb = on("measure.stopComb")

    /// Only the arguments of this launch count, so no stored value can keep the bees still.
    private static func on(_ key: String) -> Bool {
        let given = UserDefaults.standard.volatileDomain(forName: UserDefaults.argumentDomain)[key]
        return (given as? NSString)?.boolValue ?? false
    }
}
